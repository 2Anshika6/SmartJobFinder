package com.jobfinder.job;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** API shapes. Entities never leave the service layer. */
public final class JobDtos {

    private JobDtos() {
    }

    /** A job the user adds by hand, for portals where automated access isn't permitted. */
    public record CreateJobRequest(
            @NotNull Long companyId,
            @NotBlank @Size(max = 300) String title,
            @Size(max = 300) String location,
            RemoteType remoteType,
            EmploymentType employmentType,
            String applyUrl,
            @NotBlank String jdRaw,
            @Min(0) @Max(50) Short minYoe,
            @Min(0) @Max(50) Short maxYoe) {
    }

    public record JobSummary(Long id, Long companyId, String companyName, String title, String location,
                             RemoteType remoteType, String applyUrl, Instant postedAt, Instant lastSeenAt) {

        static JobSummary from(Job job) {
            return new JobSummary(job.getId(), job.getCompany().getId(), job.getCompany().getName(), job.getTitle(),
                    job.getLocation(), job.getRemoteType(), job.getApplyUrl(), job.getPostedAt(),
                    job.getLastSeenAt());
        }
    }

    public record SkillView(String skill, String category, RequirementLevel requirement, BigDecimal confidence,
                            String evidenceSpan) {

        static SkillView from(JobTech tech) {
            return new SkillView(tech.getSkill(), tech.getCategory(), tech.getRequirement(), tech.getConfidence(),
                    tech.getEvidenceSpan());
        }
    }

    public record JobDetail(JobSummary summary, EmploymentType employmentType, Short minYoe, Short maxYoe,
                            String jdRaw, boolean open, List<SkillView> skills, String extractionStatus) {
    }

    /** {@code created} is false when an identical JD already existed for the company and that job was returned. */
    public record CreateJobResult(JobDetail job, boolean created) {
    }

    public record FetchJobUrlRequest(@NotBlank String url) {
    }

    /** A preview, not a created job — nothing is persisted yet. The frontend pre-fills a CreateJobRequest form
     *  from this so a bad title guess (from the page's &lt;title&gt; tag) can be fixed before the job is created,
     *  since jobs are never editable afterward. */
    public record JobUrlPreview(String title, String jdRaw, String sourceUrl) {
    }
}
