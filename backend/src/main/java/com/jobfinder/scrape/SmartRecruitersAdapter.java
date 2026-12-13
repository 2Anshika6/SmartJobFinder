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
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * SmartRecruiters Posting API. The list endpoint ({@code GET /v1/companies/{id}/postings}) gives only a summary;
 * the full description lives behind a per-posting detail call. First page only (up to 100 postings) — bounded by
 * the per-host rate limit anyway, and 100 open reqs is far beyond what one company on this tracker will have.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SmartRecruitersAdapter implements JobSourceAdapter {

    private final PoliteHttpClient http;
    private final ObjectMapper objectMapper;

    @Override
    public AtsVendor vendor() {
        return AtsVendor.SMARTRECRUITERS;
    }

    @Override
    public List<RawJob> fetch(CareerSource source) {
        return fetchSnapshot(source).jobs();
    }

    @Override
    public BoardSnapshot fetchSnapshot(CareerSource source) {
        // Not inside the try/catch below: a failed fetch must propagate so the caller's circuit breaker sees it.
        String base = source.getApiEndpoint().replaceAll("/+$", "");
        Fetched list = http.get(URI.create(base + "?limit=100"), Kind.VENDOR_API).orElse(null);
        if (list == null || !list.ok()) {
            throw new ScrapeFetchException("SmartRecruiters", source.getBoardToken(), list == null ? null : list.status());
        }

        List<RawJob> jobs = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(list.body());
            JsonNode postings = root.path("content");
            if (!postings.isArray()) {
                throw new IllegalArgumentException("Invalid SmartRecruiters board response");
            }
            for (JsonNode posting : postings) {
                String id = posting.path("id").asText(null);
                if (id == null) {
                    continue;
                }
                JsonNode location = posting.path("location");
                String city = location.path("city").asText(null);
                boolean remoteFlag = location.path("remote").asBoolean(false);
                String employment = posting.path("typeOfEmployment").path("label").asText(null);
                jobs.add(new RawJob(
                        id,
                        posting.path("name").asText("").strip(),
                        city,
                        remoteFlag ? com.jobfinder.job.RemoteType.REMOTE : VendorText.remoteType(city),
                        VendorText.employmentType(employment),
                        parseInstant(posting.path("releasedDate").asText(null)),
                        "https://jobs.smartrecruiters.com/" + id,
                        description(base, id)));
            }
            return new BoardSnapshot(jobs, root.path("totalFound").asInt(-1) == jobs.size()
                    && postings.size() == jobs.size());
        } catch (Exception e) {
            log.warn("SmartRecruiters response parsing failed for {}: {}", source.getBoardToken(), e.toString());
            throw new ScrapeFetchException("SmartRecruiters", source.getBoardToken(), null);
        }
    }

    private String description(String base, String postingId) {
        Fetched detail = http.get(URI.create(base + "/" + postingId), Kind.VENDOR_API).orElse(null);
        if (detail == null || !detail.ok()) {
            return "";
        }
        try {
            JsonNode sections = objectMapper.readTree(detail.body()).path("jobAd").path("sections");
            StringBuilder sb = new StringBuilder();
            sections.fields().forEachRemaining(entry -> {
                JsonNode section = entry.getValue();
                sb.append(section.path("title").asText("")).append("\n")
                        .append(HtmlText.toPlainText(section.path("text").asText(""))).append("\n\n");
            });
            return sb.toString().strip();
        } catch (Exception e) {
            return "";
        }
    }

    private static Instant parseInstant(String text) {
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            try {
                return java.time.LocalDate.parse(text).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
