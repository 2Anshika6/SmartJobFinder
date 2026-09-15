package com.jobfinder.application;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;

public final class ApplicationDtos {

    private ApplicationDtos() {
    }

    public record ApplicationView(Long id, Long jobId, String jobTitle, String companyName, Long variantId,
                                  ApplicationStatus status, Instant appliedAt, String notes, Instant createdAt) {

        static ApplicationView from(JobApplication a) {
            return new ApplicationView(a.getId(), a.getJob().getId(), a.getJob().getTitle(),
                    a.getJob().getCompany().getName(), a.getVariant() == null ? null : a.getVariant().getId(),
                    a.getStatus(), a.getAppliedAt(), a.getNotes(), a.getCreatedAt());
        }
    }

    /** Upsert (PUT), same idempotent-by-natural-key shape as the rest of the API. {@code variantId} and
     *  {@code notes} are optional; omitting them leaves the existing value alone. */
    public record UpsertApplicationRequest(@NotNull ApplicationStatus status, Long variantId, String notes) {
    }
}
