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
import java.util.ArrayList;
import java.util.List;

/** Lever Postings API — {@code GET /v0/postings/{site}?mode=json}, a flat JSON array, one page. */
@Slf4j
@Component
@RequiredArgsConstructor
public class LeverAdapter implements JobSourceAdapter {

    private final PoliteHttpClient http;
    private final ObjectMapper objectMapper;

    @Override
    public AtsVendor vendor() {
        return AtsVendor.LEVER;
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
            throw new ScrapeFetchException("Lever", source.getBoardToken(), fetched == null ? null : fetched.status());
        }

        List<RawJob> jobs = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(fetched.body());
            if (!root.isArray()) {
                throw new IllegalArgumentException("Invalid Lever board response");
            }
            for (JsonNode job : root) {
                JsonNode categories = job.path("categories");
                String location = categories.path("location").asText(null);
                String commitment = categories.path("commitment").asText(null);
                String workplaceType = job.path("workplaceType").asText(null);
                jobs.add(new RawJob(
                        job.path("id").asText(null),
                        job.path("text").asText("").strip(),
                        location,
                        workplaceType != null ? VendorText.remoteType(workplaceType) : VendorText.remoteType(location),
                        VendorText.employmentType(commitment),
                        parseCreatedAt(job),
                        firstNonBlank(job.path("hostedUrl").asText(null), job.path("applyUrl").asText(null)),
                        description(job)));
            }
        } catch (Exception e) {
            log.warn("Lever response parsing failed for {}: {}", source.getBoardToken(), e.toString());
            throw new ScrapeFetchException("Lever", source.getBoardToken(), null);
        }
        return jobs;
    }

    private static String description(JsonNode job) {
        StringBuilder sb = new StringBuilder();
        String plain = job.path("descriptionPlain").asText(null);
        sb.append(plain != null && !plain.isBlank() ? plain : HtmlText.toPlainText(job.path("description").asText("")));
        for (JsonNode list : job.path("lists")) {
            sb.append("\n\n").append(list.path("text").asText("")).append("\n")
                    .append(HtmlText.toPlainText(list.path("content").asText("")));
        }
        String additional = job.path("additionalPlain").asText(null);
        sb.append("\n\n").append(additional != null ? additional : HtmlText.toPlainText(job.path("additional").asText("")));
        return sb.toString().strip();
    }

    private static Instant parseCreatedAt(JsonNode job) {
        long epochMillis = job.path("createdAt").asLong(-1);
        return epochMillis > 0 ? Instant.ofEpochMilli(epochMillis) : null;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
