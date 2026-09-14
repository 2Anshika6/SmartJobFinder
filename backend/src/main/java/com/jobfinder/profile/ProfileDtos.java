package com.jobfinder.profile;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class ProfileDtos {

    private ProfileDtos() {
    }

    /** Upsert by email — idempotent, like the tracker importer, since this is a personal single-user tool the
     *  user re-runs setup against rather than a signup form. */
    public record UpsertProfileRequest(
            @NotBlank @jakarta.validation.constraints.Size(max = 200) String name,
            @NotBlank @Email String email,
            BigDecimal totalYoe,
            List<String> targetRoles,
            List<String> targetLocations) {
    }

    public record ProfileView(Long id, String name, String email, BigDecimal totalYoe, List<String> targetRoles,
                              List<String> targetLocations) {

        static ProfileView from(UserProfile p) {
            return new ProfileView(p.getId(), p.getName(), p.getEmail(), p.getTotalYoe(), p.getTargetRoles(),
                    p.getTargetLocations());
        }
    }

    public record SkillView(Long id, String skill, String category, Short proficiency, BigDecimal years,
                            LocalDate lastUsedAt, String evidence) {

        static SkillView from(UserSkill s) {
            return new SkillView(s.getId(), s.getSkill(), s.getCategory(), s.getProficiency(), s.getYears(),
                    s.getLastUsedAt(), s.getEvidence());
        }
    }

    /** The user confirming (or correcting) what the resume parse guessed — proficiency is never inferred. */
    public record ConfirmSkillRequest(@NotNull @Min(1) @Max(5) Short proficiency, BigDecimal years,
                                      LocalDate lastUsedAt) {
    }
}
