package com.jobfinder.job.pipeline;

import com.jobfinder.company.CompanyRepository;
import com.jobfinder.config.CacheConfig;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.job.JdHasher;
import com.jobfinder.match.FitScorer;
import com.jobfinder.outbox.OutboxWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;

/**
 * Stores a discovered job exactly once per (company, JD content), however many times the event is delivered.
 * The job row and the follow-up {@code jobs.normalized} outbox row commit in one transaction.
 */
@Service
@RequiredArgsConstructor
public class JobNormalizer {

    public record Outcome(long jobId, boolean inserted) {
    }

    /*
     * One atomic statement instead of "SELECT, then INSERT if absent": two concurrent deliveries can't both see
     * "absent". On conflict the existing row is only touched (last_seen_at, is_open), which is how scrapers later
     * tell still-listed jobs from closed ones. xmax = 0 is true only for a freshly inserted row.
     */
    private static final String UPSERT = """
            INSERT INTO job (company_id, external_id, title, location, remote_type, employment_type, posted_at,
                             apply_url, jd_raw, jd_hash, first_seen_at, last_seen_at, is_open, jd_extraction_mode)
            VALUES (:companyId, :externalId, :title, :location, :remoteType, :employmentType, :postedAt,
                    :applyUrl, :jdRaw, :jdHash, now(), now(), true, 'PENDING')
            ON CONFLICT (company_id, jd_hash) WHERE career_source_id IS NULL
            DO UPDATE SET last_seen_at = now(), is_open = true
            RETURNING id, (xmax = 0) AS inserted
            """;

    private static final String UPSERT_SOURCE_POSTING = """
            INSERT INTO job (company_id, external_id, title, location, remote_type, employment_type, posted_at,
                             apply_url, jd_raw, jd_hash, first_seen_at, last_seen_at, is_open,
                             career_source_id, posting_key, jd_extraction_mode)
            VALUES (:companyId, :externalId, :title, :location, :remoteType, :employmentType, :postedAt,
                    :applyUrl, :jdRaw, :jdHash, now(), now(), true, :sourceId, :postingKey, 'PENDING')
            ON CONFLICT (career_source_id, posting_key)
            DO UPDATE SET external_id = EXCLUDED.external_id, title = EXCLUDED.title, location = EXCLUDED.location,
                          remote_type = EXCLUDED.remote_type, employment_type = EXCLUDED.employment_type,
                          posted_at = EXCLUDED.posted_at, apply_url = EXCLUDED.apply_url, jd_raw = EXCLUDED.jd_raw,
                          jd_hash = EXCLUDED.jd_hash, last_seen_at = now(), is_open = true,
                          jd_extraction_mode = CASE WHEN job.jd_hash <> EXCLUDED.jd_hash THEN 'PENDING'
                                                    ELSE job.jd_extraction_mode END,
                          jd_extraction_retry_at = CASE WHEN job.jd_hash <> EXCLUDED.jd_hash THEN NULL
                                                        ELSE job.jd_extraction_retry_at END,
                          min_yoe = CASE WHEN job.jd_hash <> EXCLUDED.jd_hash THEN NULL ELSE job.min_yoe END,
                          max_yoe = CASE WHEN job.jd_hash <> EXCLUDED.jd_hash THEN NULL ELSE job.max_yoe END,
                          responsibilities = CASE WHEN job.jd_hash <> EXCLUDED.jd_hash THEN '{}'
                                                  ELSE job.responsibilities END
            RETURNING id, (xmax = 0) AS inserted
            """;

    private final JdbcClient jdbc;
    private final CompanyRepository companyRepository;
    private final OutboxWriter outbox;

    @Transactional
    @CacheEvict(cacheNames = CacheConfig.JOBS_OPEN, allEntries = true)
    public Outcome normalize(JobDiscovered event) {
        if (!companyRepository.existsById(event.companyId())) {
            throw new InvalidEventException("Unknown company " + event.companyId());
        }
        String jdHash = JdHasher.hash(event.jdRaw());
        boolean sourced = event.sourceId() != null;
        String priorHash = null;
        if (sourced) {
            Long currentRun = jdbc.sql("""
                    SELECT coalesce(last_snapshot_run_id, 0) FROM career_source
                    WHERE id = :sourceId AND company_id = :companyId FOR UPDATE
                    """).param("sourceId", event.sourceId()).param("companyId", event.companyId())
                    .query(Long.class).optional()
                    .orElseThrow(() -> new InvalidEventException("Unknown career source " + event.sourceId()));
            if (!currentRun.equals(event.snapshotRunId())) {
                return new Outcome(0, false);
            }
            priorHash = jdbc.sql("SELECT jd_hash FROM job WHERE career_source_id = :sourceId AND posting_key = :key")
                    .param("sourceId", event.sourceId()).param("key", event.postingKey())
                    .query(String.class).optional().orElse(null);
        }
        var query = jdbc.sql(sourced ? UPSERT_SOURCE_POSTING : UPSERT)
                .param("companyId", event.companyId())
                .param("externalId", event.externalId())
                .param("title", event.title().strip())
                .param("location", event.location())
                .param("remoteType", event.remoteType() == null ? null : event.remoteType().name())
                .param("employmentType", event.employmentType() == null ? null : event.employmentType().name())
                .param("postedAt", event.postedAt() == null ? null : Timestamp.from(event.postedAt()))
                .param("applyUrl", event.applyUrl())
                .param("jdRaw", event.jdRaw())
                .param("jdHash", jdHash);
        if (sourced) query.param("sourceId", event.sourceId()).param("postingKey", event.postingKey());
        Outcome outcome = query.query((rs, n) -> new Outcome(rs.getLong("id"), rs.getBoolean("inserted"))).single();

        // Unchanged JDs produce no downstream work: no re-extraction, no LLM spend.
        if (outcome.inserted() || sourced && !jdHash.equals(priorHash)) {
            if (!outcome.inserted()) {
                jdbc.sql("DELETE FROM job_tech WHERE job_id = :id").param("id", outcome.jobId()).update();
                jdbc.sql("DELETE FROM job_match WHERE job_id = :id AND scorer_version = :version")
                        .param("id", outcome.jobId()).param("version", FitScorer.VERSION).update();
            }
            outbox.enqueue(Topics.JOBS_NORMALIZED, String.valueOf(outcome.jobId()), "job",
                    String.valueOf(outcome.jobId()), JobNormalized.TYPE,
                    new JobNormalized(outcome.jobId(), event.companyId(), jdHash));
        }
        return outcome;
    }
}
