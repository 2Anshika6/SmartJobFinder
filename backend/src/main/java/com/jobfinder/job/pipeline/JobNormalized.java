package com.jobfinder.job.pipeline;

/** Payload of {@code jobs.normalized}: a job row that is new, or whose JD content changed. */
public record JobNormalized(Long jobId, Long companyId, String jdHash) {

    public static final String TYPE = "JobNormalized";
}
