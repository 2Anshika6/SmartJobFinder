package com.jobfinder.scrape;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.CareerSource;
import com.jobfinder.portal.PoliteHttpClient;
import com.jobfinder.portal.PoliteHttpClient.Fetched;
import com.jobfinder.portal.PoliteHttpClient.Kind;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Workday CXS API. {@code career_source.api_endpoint} is the search endpoint
 * ({@code https://{tenant}.{wdN}.myworkdayjobs.com/wday/cxs/{tenant}/{site}/jobs}); the listing there has no
 * description, so each posting needs a second, detail call at {@code {searchEndpoint without "/jobs"}{externalPath}}.
 * Capped at three pages (60 postings) — Workday gives no absolute posted date in either call, so {@code postedAt}
 * is left null rather than guessed.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkdayAdapter implements JobSourceAdapter {

    private static final int PAGE_SIZE = 20;
    private static final int MAX_PAGES = 3;

    private final PoliteHttpClient http;
    private final ObjectMapper objectMapper;

    @Override
    public AtsVendor vendor() {
        return AtsVendor.WORKDAY;
    }

    @Override
    public List<RawJob> fetch(CareerSource source) {
        return fetchSnapshot(source).jobs();
    }

    @Override
    public BoardSnapshot fetchSnapshot(CareerSource source) {
        List<RawJob> jobs = new ArrayList<>();
        String searchEndpoint = source.getApiEndpoint();
        if (searchEndpoint == null || !searchEndpoint.endsWith("/jobs")) {
            log.warn("Unexpected Workday api_endpoint shape for {}: {}", source.getBoardToken(), searchEndpoint);
            throw new ScrapeFetchException("Workday", source.getBoardToken(), null);
        }
        String detailBase = searchEndpoint.substring(0, searchEndpoint.length() - "/jobs".length());
        URI endpointUri = URI.create(searchEndpoint);
        String host = endpointUri.getScheme() + "://" + endpointUri.getAuthority();
        String[] tokenParts = source.getBoardToken() == null ? new String[0] : source.getBoardToken().split("/");
        String site = tokenParts.length == 3 ? tokenParts[2] : null;
        try {
            int offset = 0;
            int listed = 0;
            for (int page = 0; page < MAX_PAGES; page++) {
                String body = "{\"appliedFacets\":{},\"limit\":%d,\"offset\":%d,\"searchText\":\"\"}"
                        .formatted(PAGE_SIZE, offset);
                Fetched fetched = http.post(URI.create(searchEndpoint), Kind.VENDOR_API, body).orElse(null);
                if (fetched == null || !fetched.ok()) {
                    if (page == 0) {
                        // The first page failing means the board itself couldn't be reached — propagate so the
                        // circuit breaker sees it. A later page failing after we already have real postings is
                        // just "stop paginating", not a fetch failure worth losing those postings over.
                        throw new ScrapeFetchException("Workday", source.getBoardToken(),
                                fetched == null ? null : fetched.status());
                    }
                    return new BoardSnapshot(jobs, false);
                }
                JsonNode root = objectMapper.readTree(fetched.body());
                JsonNode postings = root.path("jobPostings");
                if (!postings.isArray()) {
                    throw new IllegalArgumentException("Invalid Workday board response");
                }
                for (JsonNode posting : postings) {
                    fetchOne(detailBase, host, site, posting).ifPresent(jobs::add);
                }
                listed += postings.size();
                int total = root.path("total").asInt(-1);
                if (listed == total) {
                    return new BoardSnapshot(jobs, jobs.size() == listed);
                }
                if (postings.isEmpty()) {
                    return new BoardSnapshot(jobs, false);
                }
                offset += PAGE_SIZE;
            }
        } catch (ScrapeFetchException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Workday response parsing failed for {}: {}", source.getBoardToken(), e.toString());
            throw new ScrapeFetchException("Workday", source.getBoardToken(), null);
        }
        return new BoardSnapshot(jobs, false);
    }

    private java.util.Optional<RawJob> fetchOne(String detailBase, String host, String site, JsonNode posting) {
        String externalPath = posting.path("externalPath").asText(null);
        if (externalPath == null) {
            return java.util.Optional.empty();
        }
        Fetched detail = http.get(URI.create(detailBase + externalPath), Kind.VENDOR_API).orElse(null);
        if (detail == null || !detail.ok()) {
            return java.util.Optional.empty();
        }
        try {
            JsonNode info = objectMapper.readTree(detail.body()).path("jobPostingInfo");
            String location = firstNonBlank(info.path("location").asText(null), posting.path("locationsText").asText(null));
            String externalUrl = info.path("externalUrl").asText(null);
            String publicUrl = site != null ? host + "/" + site + externalPath : host + externalPath;
            return java.util.Optional.of(new RawJob(
                    info.path("jobReqId").asText(posting.path("bulletFields").path(0).asText(null)),
                    info.path("title").asText(posting.path("title").asText("")).strip(),
                    location,
                    VendorText.remoteType(location),
                    null,
                    null,
                    firstNonBlank(externalUrl, publicUrl),
                    HtmlText.toPlainText(info.path("jobDescription").asText(""))));
        } catch (Exception e) {
            return java.util.Optional.empty();
        }
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
