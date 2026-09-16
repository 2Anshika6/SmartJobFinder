package com.jobfinder.job;

import com.jobfinder.job.JobDtos.JobUrlPreview;
import com.jobfinder.portal.PoliteHttpClient;
import com.jobfinder.portal.PoliteHttpClient.Fetched;
import com.jobfinder.portal.PoliteHttpClient.Kind;
import com.jobfinder.scrape.HtmlText;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Paste a job posting URL" — a single, on-demand fetch of a page the user is explicitly pointing at, not a
 * scrape. Goes through the same {@link PoliteHttpClient} every scrape adapter uses (robots.txt, SSRF-safety,
 * per-host rate limiting), so this never bypasses anything the recurring scrape wouldn't also respect; the
 * difference is scope (one page, once) and that this reuses the manual-add path (JobController.addJob), never
 * feeding an unresolved career source.
 */
@Service
@RequiredArgsConstructor
public class JobUrlImportService {

    private static final Pattern TITLE_TAG = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");

    private final PoliteHttpClient http;

    /** Fetches and extracts only — nothing is persisted. The frontend shows this as an editable preview before
     *  the user actually submits it as a job, since jobs are immutable once created (JobController). */
    public JobUrlPreview fetchPreview(String url) {
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (IllegalArgumentException e) {
            throw new JobUrlFetchException(url);
        }
        Fetched fetched = http.get(uri, Kind.COMPANY_SITE).filter(Fetched::ok)
                .orElseThrow(() -> new JobUrlFetchException(url));
        String jdText = HtmlText.toPlainText(fetched.body());
        if (jdText.isBlank()) {
            throw new JobUrlFetchException(url);
        }
        return new JobUrlPreview(guessTitle(fetched.body()), jdText, fetched.finalUri().toString());
    }

    // Job posting pages near-universally format <title> as "Job Title - Company | Careers" or similar; take
    // only the part before the first separator rather than the whole tag, which is usually more noise than title.
    private static final Pattern TITLE_SEPARATOR = Pattern.compile("\\s+[-|\u2013\u2014]\\s+");

    private static String guessTitle(String html) {
        Matcher matcher = TITLE_TAG.matcher(html);
        if (!matcher.find()) {
            return "";
        }
        String fullTitle = HtmlText.toPlainText(matcher.group(1)).strip();
        Matcher separator = TITLE_SEPARATOR.matcher(fullTitle);
        return separator.find() ? fullTitle.substring(0, separator.start()).strip() : fullTitle;
    }
}
