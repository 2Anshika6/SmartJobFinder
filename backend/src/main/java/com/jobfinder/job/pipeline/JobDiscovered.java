package com.jobfinder.job.pipeline;

import com.jobfinder.job.EmploymentType;
import com.jobfinder.job.RemoteType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** Payload of {@code jobs.discovered}: one posting as a scraper found it. */
public record JobDiscovered(
        @NotNull Long companyId,
        @Size(max = 200) String externalId,
        @NotBlank @Size(max = 300) String title,
        @Size(max = 300) String location,
        RemoteType remoteType,
        EmploymentType employmentType,
        Instant postedAt,
        String applyUrl,
        @NotBlank String jdRaw) {

    public static final String TYPE = "JobDiscovered";
}
