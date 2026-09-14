package com.jobfinder.portal;

import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.Confidence;
import com.jobfinder.company.ScrapeStrategy;
import com.jobfinder.portal.PoliteHttpClient.Fetched;
import com.jobfinder.portal.PoliteHttpClient.Kind;
import com.jobfinder.portal.VendorFingerprints.Detection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Proposes career sources for one company:
 * <ol>
 *   <li>probe the public job-board APIs under a few slug spellings;</li>
 *   <li>if nothing conclusive, read the company's own careers page and look for vendor links in it.</li>
 * </ol>
 * It returns every plausible candidate with evidence rather than guessing one: choosing is the reviewer's job.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PortalResolver {

    private final AtsProbes probes;
    private final PoliteHttpClient http;
    private final PortalProperties properties;

    public List<PortalCandidate> resolve(String companyName) {
        Map<String, PortalCandidate> candidates = new LinkedHashMap<>();
        List<String> slugs = SlugCandidates.of(companyName, properties.maxSlugCandidates());

        for (String slug : slugs) {
            probeApis(slug, companyName).forEach(c -> keepBest(candidates, c));
            if (hasHigh(candidates)) {
                return List.copyOf(candidates.values());
            }
        }

        for (String slug : slugs) {
            Optional<Fetched> page = careersPage(slug);
            if (page.isPresent()) {
                fromCareersPage(page.get(), companyName).forEach(c -> keepBest(candidates, c));
                break;
            }
        }
        return List.copyOf(candidates.values());
    }

    private List<PortalCandidate> probeApis(String slug, String companyName) {
        List<PortalCandidate> found = new ArrayList<>();
        probes.greenhouse(slug, companyName).ifPresent(found::add);
        probes.lever(slug).ifPresent(found::add);
        probes.ashby(slug).ifPresent(found::add);
        probes.smartRecruiters(slug, companyName).ifPresent(found::add);
        return found;
    }

    private Optional<Fetched> careersPage(String slug) {
        for (String template : properties.careersUrlTemplates()) {
            URI uri;
            try {
                uri = URI.create(template.replace("{slug}", slug));
            } catch (IllegalArgumentException e) {
                continue;
            }
            Optional<Fetched> page = http.get(uri, Kind.COMPANY_SITE).filter(Fetched::ok);
            if (page.isPresent()) {
                return page;
            }
        }
        return Optional.empty();
    }

    /** A vendor linked from the company's own site is strong evidence, so confirmed links are HIGH. */
    private List<PortalCandidate> fromCareersPage(Fetched page, String companyName) {
        String where = page.finalUri().toString();
        List<PortalCandidate> found = new ArrayList<>();
        for (Detection d : VendorFingerprints.detect(where + "\n" + page.body())) {
            String evidence = "Linked from the company careers page " + where;
            Optional<PortalCandidate> confirmed = switch (d.vendor()) {
                case GREENHOUSE -> probes.greenhouse(d.token(), companyName);
                case LEVER -> probes.lever(d.token());
                case ASHBY -> probes.ashby(d.token());
                case SMARTRECRUITERS -> probes.smartRecruiters(d.token(), companyName);
                default -> Optional.empty();
            };
            if (confirmed.isPresent()) {
                found.add(confirmed.get().withConfidence(Confidence.HIGH, evidence));
            } else {
                found.add(unprobed(d, evidence));
            }
        }
        return found;
    }

    /** Vendors without a public list API get a descriptor for review; scraping strategy is decided in Phase 4b. */
    private static PortalCandidate unprobed(Detection d, String evidence) {
        return switch (d.vendor()) {
            case WORKDAY -> {
                String[] parts = d.token().split("/"); // tenant, wdN, site
                String host = "https://" + parts[0] + "." + parts[1] + ".myworkdayjobs.com";
                yield new PortalCandidate(AtsVendor.WORKDAY, d.token(), host + "/" + parts[2],
                        host + "/wday/cxs/" + parts[0] + "/" + parts[2] + "/jobs", ScrapeStrategy.JSON_POST,
                        Confidence.HIGH, evidence);
            }
            case GREENHOUSE, LEVER, ASHBY, SMARTRECRUITERS ->
                    new PortalCandidate(d.vendor(), d.token(), publicBoardUrl(d), null, ScrapeStrategy.MANUAL,
                            Confidence.LOW, evidence + "; but the vendor API did not confirm board '" + d.token() + "'");
            default -> new PortalCandidate(d.vendor(), d.token(), "https://" + hostFor(d), null,
                    ScrapeStrategy.MANUAL, Confidence.HIGH, evidence + "; no JobFit adapter for this vendor yet");
        };
    }

    private static String publicBoardUrl(Detection d) {
        return switch (d.vendor()) {
            case GREENHOUSE -> "https://job-boards.greenhouse.io/" + d.token();
            case LEVER -> "https://jobs.lever.co/" + d.token();
            case ASHBY -> "https://jobs.ashbyhq.com/" + d.token();
            default -> "https://careers.smartrecruiters.com/" + d.token();
        };
    }

    private static String hostFor(Detection d) {
        return switch (d.vendor()) {
            case ICIMS -> d.token() + ".icims.com";
            case EIGHTFOLD -> d.token() + ".eightfold.ai";
            case DARWINBOX -> d.token() + ".darwinbox.in";
            default -> d.token(); // SuccessFactors and Oracle tokens are already hosts
        };
    }

    private static void keepBest(Map<String, PortalCandidate> candidates, PortalCandidate candidate) {
        candidates.merge(candidate.vendor() + ":" + candidate.boardToken(), candidate,
                (a, b) -> a.confidence().compareTo(b.confidence()) <= 0 ? a : b);
    }

    private static boolean hasHigh(Map<String, PortalCandidate> candidates) {
        return candidates.values().stream().anyMatch(c -> c.confidence() == Confidence.HIGH);
    }
}
