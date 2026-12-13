package com.jobfinder.job;

import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.JobDtos.CreateJobRequest;
import com.jobfinder.job.JobDtos.CreateJobResult;
import com.jobfinder.job.JobDtos.JobDetail;
import com.jobfinder.job.JobDtos.JobSummary;
import com.jobfinder.job.JobDtos.SkillView;
import com.jobfinder.job.pipeline.JobNormalized;
import com.jobfinder.config.CacheConfig;
import com.jobfinder.events.Topics;
import com.jobfinder.outbox.OutboxWriter;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class JobService {

    /**
     * Title matches an engineering role... (Phase 5). Word-boundary, case-insensitive Postgres regex, same rule
     * for every company - filtering is never company-specific.
     */
    private static final String ROLE_INCLUDE_PATTERN = "\\y(engineer|developer|sdet|sre|architect)\\y";
    /** ...minus the roles that only contain the word "engineer" incidentally. */
    private static final String ROLE_EXCLUDE_PATTERN = "\\y(sales|solutions|customer|field)\\s+engineer";

    private final JobRepository jobRepository;
    private final JobTechRepository jobTechRepository;
    private final CompanyRepository companyRepository;
    private final DismissedJobRepository dismissedJobRepository;
    private final JdbcClient jdbc;
    private final OutboxWriter outbox;

    /**
     * Pure-SQL filtering (Phase 5): role family by title regex, minus common false positives, plus an experience
     * ceiling with a deliberate +1 slack since JD minimums are aspirational. A job with no {@code min_yoe} yet
     * (extraction hasn't run) is never excluded by the experience filter - absence of data isn't a disqualifier.
     * Jobs this user has dismissed are excluded regardless of the other filters - dismissing is per-user and
     * never touches the job row itself, so it has no effect on anyone else's feed.
     */
    public List<JobSummary> listFiltered(boolean roleFilter, Integer userYoe, Long userId) {
        if (userYoe != null && userYoe < 0) {
            throw new IllegalArgumentException("Experience must be non-negative");
        }
        Short maxAcceptableYoe = userYoe == null ? null : (short) Math.min((long) userYoe + 1, Short.MAX_VALUE);
        return jdbc.sql("""
                        SELECT j.id, j.company_id, c.name AS company_name, j.title, j.location, j.remote_type,
                               j.apply_url, j.posted_at, j.last_seen_at
                        FROM job j JOIN company c ON c.id = j.company_id
                        WHERE j.is_open = true
                          AND (:roleFilter = false OR (j.title ~* :includePattern AND j.title !~* :excludePattern))
                          AND (:maxYoe::smallint IS NULL OR j.min_yoe IS NULL OR j.min_yoe <= :maxYoe)
                          AND NOT EXISTS (SELECT 1 FROM dismissed_job d WHERE d.job_id = j.id AND d.user_id = :userId)
                        ORDER BY j.last_seen_at DESC
                        """)
                .param("roleFilter", roleFilter)
                .param("includePattern", ROLE_INCLUDE_PATTERN)
                .param("excludePattern", ROLE_EXCLUDE_PATTERN)
                .param("maxYoe", maxAcceptableYoe)
                .param("userId", userId)
                .query((rs, n) -> new JobSummary(rs.getLong("id"), rs.getLong("company_id"),
                        rs.getString("company_name"), rs.getString("title"), rs.getString("location"),
                        rs.getString("remote_type") == null ? null : RemoteType.valueOf(rs.getString("remote_type")),
                        rs.getString("apply_url"), instant(rs, "posted_at"), instant(rs, "last_seen_at")))
                .list();
    }

    @Transactional
    public void dismiss(Long jobId, Long userId) {
        if (dismissedJobRepository.findByJobIdAndUserId(jobId, userId).isPresent()) {
            return;
        }
        if (!jobRepository.existsById(jobId)) {
            throw new EntityNotFoundException("Job " + jobId + " not found");
        }
        DismissedJob dismissed = new DismissedJob();
        dismissed.setJobId(jobId);
        dismissed.setUserId(userId);
        dismissedJobRepository.save(dismissed);
    }

    @Transactional
    public void undismiss(Long jobId, Long userId) {
        dismissedJobRepository.deleteByJobIdAndUserId(jobId, userId);
    }

    private static java.time.Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        java.sql.Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    public Optional<JobDetail> get(Long id) {
        return jobRepository.findWithCompanyById(id).map(this::toDetail);
    }

    /** Idempotent on (company, JD content): re-submitting the same description returns the existing job. */
    @Transactional
    @CacheEvict(cacheNames = CacheConfig.JOBS_OPEN, allEntries = true)
    public CreateJobResult createManual(CreateJobRequest request) {
        if (request.minYoe() != null && request.maxYoe() != null && request.minYoe() > request.maxYoe()) {
            throw new IllegalArgumentException("minYoe must not exceed maxYoe");
        }
        Company company = companyRepository.findById(request.companyId())
                .orElseThrow(() -> new EntityNotFoundException("Company " + request.companyId() + " not found"));
        String jdHash = JdHasher.hash(request.jdRaw());

        Optional<Job> existing = jobRepository.findManualByCompanyIdAndJdHash(company.getId(), jdHash);
        if (existing.isPresent()) {
            return new CreateJobResult(toDetail(existing.get()), false);
        }

        Job job = new Job();
        job.setCompany(company);
        job.setTitle(request.title().strip());
        job.setLocation(request.location());
        job.setRemoteType(request.remoteType());
        job.setEmploymentType(request.employmentType());
        job.setApplyUrl(request.applyUrl());
        job.setJdRaw(request.jdRaw());
        job.setJdHash(jdHash);
        job.setJdExtractionMode("PENDING");
        job.setMinYoe(request.minYoe());
        job.setMaxYoe(request.maxYoe());
        Job saved = jobRepository.saveAndFlush(job);
        String key = saved.getId().toString();
        outbox.enqueue(Topics.JOBS_NORMALIZED, key, "job", key, JobNormalized.TYPE,
                new JobNormalized(saved.getId(), company.getId(), jdHash));
        return new CreateJobResult(toDetail(saved), true);
    }

    private JobDetail toDetail(Job job) {
        List<SkillView> skills = jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(job.getId()).stream()
                .map(SkillView::from)
                .toList();
        return new JobDetail(JobSummary.from(job), job.getEmploymentType(), job.getMinYoe(), job.getMaxYoe(),
                job.getJdRaw(), job.isOpen(), skills, job.getJdExtractionMode());
    }
}
