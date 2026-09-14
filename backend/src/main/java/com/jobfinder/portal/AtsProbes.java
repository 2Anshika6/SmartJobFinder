package com.jobfinder.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.Confidence;
import com.jobfinder.company.ScrapeStrategy;
import com.jobfinder.portal.PoliteHttpClient.Fetched;
import com.jobfinder.portal.PoliteHttpClient.Kind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Asks each vendor's public job-board API whether a board exists under a slug. These APIs are published by the
 * vendors for exactly this kind of read-only access; no authentication is bypassed and nothing is submitted.
 * Stored URLs are always the canonical public ones, regardless of the (test-overridable) probe base URL.
 */
@Component
@RequiredArgsConstructor
public class AtsProbes {

    private final PoliteHttpClient http;
    private final PortalProperties properties;
    private final ObjectMapper objectMapper;

    /** Greenhouse exposes the board's display name, so a name match is strong evidence. */
    public Optional<PortalCandidate> greenhouse(String slug, String companyName) {
        Optional<JsonNode> board = json(properties.greenhouseApi(), "/v1/boards/" + enc(slug));
        if (board.isEmpty() || !board.get().hasNonNull("name")) {
            return Optional.empty();
        }
        String boardName = board.get().get("name").asText();
        int jobs = json(properties.greenhouseApi(), "/v1/boards/" + enc(slug) + "/jobs")
                .map(n -> n.path("jobs").size()).orElse(0);
        boolean nameMatches = SlugCandidates.sameCompany(companyName, boardName);
        return Optional.of(new PortalCandidate(AtsVendor.GREENHOUSE, slug,
                "https://job-boards.greenhouse.io/" + slug,
                "https://boards-api.greenhouse.io/v1/boards/" + slug + "/jobs?content=true",
                ScrapeStrategy.API,
                nameMatches && jobs > 0 ? Confidence.HIGH : nameMatches ? Confidence.MEDIUM : Confidence.LOW,
                "Greenhouse board '" + slug + "' is named '" + boardName + "' with " + jobs + " open jobs"
                        + (nameMatches ? "" : " (name does not match)")));
    }

    /** Lever returns 404 for unknown slugs and a JSON array otherwise; it exposes no company name. */
    public Optional<PortalCandidate> lever(String slug) {
        return json(properties.leverApi(), "/v0/postings/" + enc(slug) + "?mode=json&limit=100")
                .filter(JsonNode::isArray)
                .map(postings -> new PortalCandidate(AtsVendor.LEVER, slug,
                        "https://jobs.lever.co/" + slug,
                        "https://api.lever.co/v0/postings/" + slug + "?mode=json",
                        ScrapeStrategy.API,
                        postings.size() > 0 ? Confidence.MEDIUM : Confidence.LOW,
                        "Lever board '" + slug + "' exists with " + countLabel(postings.size(), 100)
                                + " open jobs; Lever does not expose the company name"));
    }

    /** Ashby likewise exposes no organisation name. */
    public Optional<PortalCandidate> ashby(String slug) {
        return json(properties.ashbyApi(), "/posting-api/job-board/" + enc(slug))
                .filter(n -> n.path("jobs").isArray())
                .map(n -> new PortalCandidate(AtsVendor.ASHBY, slug,
                        "https://jobs.ashbyhq.com/" + slug,
                        "https://api.ashbyhq.com/posting-api/job-board/" + slug,
                        ScrapeStrategy.API,
                        n.path("jobs").size() > 0 ? Confidence.MEDIUM : Confidence.LOW,
                        "Ashby board '" + slug + "' exists with " + n.path("jobs").size()
                                + " open jobs; Ashby does not expose the company name"));
    }

    /** SmartRecruiters answers 200 with totalFound 0 for unknown companies, so only a non-empty result counts. */
    public Optional<PortalCandidate> smartRecruiters(String slug, String companyName) {
        return json(properties.smartrecruitersApi(), "/v1/companies/" + enc(slug) + "/postings?limit=1")
                .filter(n -> n.path("totalFound").asInt(0) > 0)
                .map(n -> {
                    String reported = n.path("content").path(0).path("company").path("name").asText("");
                    boolean nameMatches = SlugCandidates.sameCompany(companyName, reported);
                    return new PortalCandidate(AtsVendor.SMARTRECRUITERS, slug,
                            "https://careers.smartrecruiters.com/" + slug,
                            "https://api.smartrecruiters.com/v1/companies/" + slug + "/postings",
                            ScrapeStrategy.API,
                            nameMatches ? Confidence.HIGH : Confidence.LOW,
                            "SmartRecruiters company '" + slug + "' reports name '" + reported + "' with "
                                    + n.path("totalFound").asInt() + " open jobs"
                                    + (nameMatches ? "" : " (name does not match)"));
                });
    }

    private Optional<JsonNode> json(URI base, String pathAndQuery) {
        URI uri = URI.create(base.toString().replaceAll("/+$", "") + pathAndQuery);
        return http.get(uri, Kind.VENDOR_API)
                .filter(Fetched::ok)
                .flatMap(f -> {
                    try {
                        return Optional.of(objectMapper.readTree(f.body()));
                    } catch (IOException e) {
                        return Optional.empty();
                    }
                });
    }

    private static String enc(String slug) {
        return URLEncoder.encode(slug, StandardCharsets.UTF_8);
    }

    private static String countLabel(int count, int cap) {
        return count >= cap ? cap + "+" : String.valueOf(count);
    }
}
