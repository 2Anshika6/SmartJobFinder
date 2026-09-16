package com.jobfinder.job;

/** The URL couldn't be fetched at all — blocked by robots.txt, resolves to a private address, timed out, or
 *  returned a non-2xx status. {@link com.jobfinder.portal.PoliteHttpClient} already applies every scraping
 *  constraint (robots.txt, SSRF-safety, rate limiting); this is just "so nothing usable came back." */
public class JobUrlFetchException extends RuntimeException {
    public JobUrlFetchException(String url) {
        super("Could not fetch " + url + " — it may block automated access, or the URL may be wrong");
    }
}
