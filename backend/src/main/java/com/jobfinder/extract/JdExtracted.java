package com.jobfinder.extract;

/** Payload of {@code jd.extracted}: skills for this job were (re-)computed. Consumed by the Matcher (Phase 8a). */
public record JdExtracted(Long jobId, Long companyId, String jdHash, int skillCount) {

    public static final String TYPE = "JdExtracted";
}
