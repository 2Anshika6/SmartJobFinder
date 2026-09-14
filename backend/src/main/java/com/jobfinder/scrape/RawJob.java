package com.jobfinder.scrape;

import com.jobfinder.job.EmploymentType;
import com.jobfinder.job.RemoteType;

import java.time.Instant;

/**
 * One posting as an adapter found it, before it becomes a {@code jobs.discovered} event. {@code jdRaw} is plain
 * text: adapters strip vendor HTML so downstream hashing and extraction see the same text a human would read.
 */
public record RawJob(
        String externalId,
        String title,
        String location,
        RemoteType remoteType,
        EmploymentType employmentType,
        Instant postedAt,
        String applyUrl,
        String jdRaw) {
}
