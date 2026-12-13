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

/** Ashby Job Posting API — {@code GET /posting-api/job-board/{name}}, one page including full descriptions. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AshbyAdapter implements JobSourceAdapter {

    private final PoliteHttpClient http;
    private final ObjectMapper objectMapper;

    @Override
    public AtsVendor vendor() {
        return AtsVendor.ASHBY;
    }

    @Override
    public boolean returnsCompleteBoard() {
        return true;
    }

    @Override
    public List<RawJob> fetch(CareerSource source) {
        // Not inside the try/catch below: a failed fetch must propagate so the caller's circuit breaker sees it.
        Fetched fetched = http.get(URI.create(source.getApiEndpoint()), Kind.VENDOR_API).orElse(null);
        if (fetched == null || !fetched.ok()) {
            throw new ScrapeFetchException("Ashby", source.getBoardToken(), fetched == null ? null : fetched.status());
        }

        List<RawJob> jobs = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(fetched.body());
            JsonNode postings = root.path("jobs");
            if (!postings.isArray()) {
                throw new IllegalArgumentException("Invalid Ashby board response");
            }
            for (JsonNode job : postings) {
                if (job.hasNonNull("isListed") && !job.get("isListed").asBoolean(true)) {
                    continue;
                }
                String location = job.path("location").asText(null);
                boolean explicitRemote = job.path("isRemote").asBoolean(false);
                jobs.add(new RawJob(
                        job.path("id").asText(null),
                        job.path("title").asText("").strip(),
                        location,
                        explicitRemote ? com.jobfinder.job.RemoteType.REMOTE : VendorText.remoteType(location),
                        VendorText.employmentType(job.path("employmentType").asText(null)),
                        parseInstant(job.path("publishedAt").asText(null)),
                        firstNonBlank(job.path("jobUrl").asText(null), job.path("applyUrl").asText(null)),
                        description(job)));
            }
        } catch (Exception e) {
            log.warn("Ashby response parsing failed for {}: {}", source.getBoardToken(), e.toString());
            throw new ScrapeFetchException("Ashby", source.getBoardToken(), null);
        }
        return jobs;
    }

    private static String description(JsonNode job) {
        String plain = job.path("descriptionPlain").asText(null);
        if (plain != null && !plain.isBlank()) {
            return plain.strip();
        }
        String html = job.path("descriptionHtml").asText(null);
        if (html == null) {
            html = job.path("description").asText("");
        }
        return HtmlText.toPlainText(html);
    }

    private static Instant parseInstant(String text) {
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
