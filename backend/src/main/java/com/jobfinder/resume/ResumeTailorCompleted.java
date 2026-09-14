package com.jobfinder.resume;

/** Payload of {@code resume.tailor.completed}: tailoring finished, PASSED or REJECTED by the claim guard. */
public record ResumeTailorCompleted(Long variantId, Long jobId, ClaimGuardStatus claimGuardStatus) {

    public static final String TYPE = "ResumeTailorCompleted";
}
