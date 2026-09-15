package com.jobfinder.scrape;

/**
 * Thrown by an adapter when the vendor's API itself couldn't be reached or answered with a non-2xx status —
 * as opposed to a 200 OK with zero postings, which is a legitimate, non-failing outcome. This is the signal
 * {@link JobScrapeService}'s per-vendor circuit breaker (Phase 12) reacts to; without this distinction, "the
 * board is genuinely empty today" and "the vendor is down" would look identical to the circuit breaker.
 */
public class ScrapeFetchException extends RuntimeException {

    public ScrapeFetchException(String vendor, String boardToken, Integer status) {
        super("%s fetch failed for %s (status=%s)".formatted(vendor, boardToken, status));
    }
}
