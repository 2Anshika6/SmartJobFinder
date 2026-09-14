package com.jobfinder.profile;

/** Payload of {@code profile.updated}: the user's profile or skills changed, so every job_match needs
 *  recomputing (Phase 8a). Key is user_id — one partition is enough; this fires rarely. */
public record ProfileUpdated(Long userId) {

    public static final String TYPE = "ProfileUpdated";
}
