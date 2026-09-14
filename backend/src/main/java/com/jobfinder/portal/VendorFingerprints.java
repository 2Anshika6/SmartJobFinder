package com.jobfinder.portal;

import com.jobfinder.company.AtsVendor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises ATS vendors from URLs embedded in a careers page (links, iframes, script src) or from where the page
 * redirected to. Detection is by vendor URL shape, never by company name.
 */
public final class VendorFingerprints {

    /** {@code token} is the vendor-side id: board slug, or "tenant/wdN/site" for Workday; null when not extractable. */
    public record Detection(AtsVendor vendor, String token) {
    }

    private static final Map<AtsVendor, Pattern> PATTERNS = new LinkedHashMap<>();

    static {
        PATTERNS.put(AtsVendor.GREENHOUSE, Pattern.compile(
                "(?:boards|job-boards)(?:\\.eu)?\\.greenhouse\\.io/(?:embed/job_board(?:/js)?\\?for=)?([A-Za-z0-9_-]+)"));
        PATTERNS.put(AtsVendor.LEVER, Pattern.compile("jobs\\.(?:eu\\.)?lever\\.co/([A-Za-z0-9_.-]+)"));
        PATTERNS.put(AtsVendor.ASHBY, Pattern.compile("jobs\\.ashbyhq\\.com/([A-Za-z0-9_.%-]+)"));
        PATTERNS.put(AtsVendor.SMARTRECRUITERS, Pattern.compile("(?:careers|jobs)\\.smartrecruiters\\.com/([A-Za-z0-9_-]+)"));
        PATTERNS.put(AtsVendor.WORKDAY, Pattern.compile(
                "([a-z0-9-]+)\\.(wd\\d+)\\.myworkdayjobs\\.com/(?:[a-z]{2}-[A-Z]{2}/)?([A-Za-z0-9_-]+)"));
        PATTERNS.put(AtsVendor.ICIMS, Pattern.compile("([a-z0-9-]+)\\.icims\\.com"));
        PATTERNS.put(AtsVendor.SUCCESSFACTORS, Pattern.compile("((?:career|jobs)[0-9a-z]*\\.(?:sap)?successfactors\\.(?:com|eu))"));
        PATTERNS.put(AtsVendor.ORACLE, Pattern.compile("([a-z0-9-]+\\.fa\\.[a-z0-9.-]+\\.oraclecloud\\.com)/hcmUI/CandidateExperience"));
        PATTERNS.put(AtsVendor.EIGHTFOLD, Pattern.compile("([a-z0-9-]+)\\.eightfold\\.ai"));
        PATTERNS.put(AtsVendor.DARWINBOX, Pattern.compile("([a-z0-9-]+)\\.darwinbox\\.in"));
    }

    /** Path segments that appear after a vendor host but are not board slugs. */
    private static final List<String> NOT_A_SLUG = List.of("embed", "api", "v0", "v1", "static", "assets", "js",
            "css", "images", "favicon", "www", "careers", "jobs", "search");

    private VendorFingerprints() {
    }

    /** One detection per vendor+token, in order of first appearance per vendor. */
    public static List<Detection> detect(String text) {
        Map<String, Detection> found = new LinkedHashMap<>();
        for (Map.Entry<AtsVendor, Pattern> entry : PATTERNS.entrySet()) {
            Matcher m = entry.getValue().matcher(text);
            while (m.find()) {
                String token = token(entry.getKey(), m);
                if (token != null) {
                    found.putIfAbsent(entry.getKey() + ":" + token, new Detection(entry.getKey(), token));
                }
            }
        }
        return List.copyOf(found.values());
    }

    private static String token(AtsVendor vendor, Matcher m) {
        if (vendor == AtsVendor.WORKDAY) {
            return m.group(1) + "/" + m.group(2) + "/" + m.group(3);
        }
        String token = m.group(1);
        if (vendor != AtsVendor.SUCCESSFACTORS && vendor != AtsVendor.ORACLE && NOT_A_SLUG.contains(token.toLowerCase())) {
            return null;
        }
        return token;
    }
}
