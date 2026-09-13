package com.jobfinder.job;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Content fingerprint of a job description. Whitespace and case are normalised first, so a re-scrape that only
 * changes formatting maps to the same hash — and therefore the same job row and the same cached LLM extraction.
 */
public final class JdHasher {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private JdHasher() {
    }

    public static String hash(String jdRaw) {
        String normalized = WHITESPACE.matcher(jdRaw.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every JVM", e);
        }
    }
}
