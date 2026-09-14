package com.jobfinder.resume;

/** Payload of {@code resume.tailor.requested}: the user asked for a tailored resume for one job. */
public record ResumeTailorRequested(Long variantId, Long jobId, Long userId) {

    public static final String TYPE = "ResumeTailorRequested";
}
