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
 * Greenhouse Job Board API — {@code GET /v1/boards/{token}/jobs?content=true}, one page, everything included.
 * Published by Greenhouse for exactly this: read-only, unauthenticated, no rate limit stated beyond politeness.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GreenhouseAdapter implements JobSourceAdapter {

    private final PoliteHttpClient http;
    private final ObjectMapper objectMapper;

    @Override
    public AtsVendor vendor() {
        return AtsVendor.GREENHOUSE;
    }

    @Override
    public boolean returnsCompleteBoard() {
        return true;
    }

    @Override
    public List<RawJob> fetch(CareerSource source) {
        // Not inside the try/catch below: a failed fetch (network error, non-2xx) must propagate so the
        // caller's circuit breaker sees it. Only the parsing that follows is defensively swallowed.
        Fetched fetched = http.get(URI.create(source.getApiEndpoint()), Kind.VENDOR_API).orElse(null);
        if (fetched == null || !fetched.ok()) {
            throw new ScrapeFetchException("Greenhouse", source.getBoardToken(), fetched == null ? null : fetched.status());
        }

        List<RawJob> jobs = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(fetched.body());
            JsonNode postings = root.path("jobs");
            if (!postings.isArray()) {
                throw new IllegalArgumentException("Invalid Greenhouse board response");
            }
            for (JsonNode job : postings) {
                String locationName = job.path("location").path("name").asText(null);
                jobs.add(new RawJob(
                        job.path("id").asText(null),
                        job.path("title").asText("").strip(),
                        locationName,
                        VendorText.remoteType(locationName),
                        null,
                        parseInstant(job.path("updated_at").asText(null)),
                        job.path("absolute_url").asText(null),
                        HtmlText.toPlainText(job.path("content").asText(""))));
            }
        } catch (Exception e) {
            log.warn("Greenhouse response parsing failed for {}: {}", source.getBoardToken(), e.toString());
            throw new ScrapeFetchException("Greenhouse", source.getBoardToken(), null);
        }
        return jobs;
    }

    private static Instant parseInstant(String text) {
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            try {
                return java.time.OffsetDateTime.parse(text).toInstant();
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
    }
}
