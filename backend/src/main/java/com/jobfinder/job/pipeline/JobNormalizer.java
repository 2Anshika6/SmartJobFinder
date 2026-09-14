package com.jobfinder.job.pipeline;

import com.jobfinder.company.CompanyRepository;
import com.jobfinder.config.CacheConfig;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.job.JdHasher;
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
                             apply_url, jd_raw, jd_hash, first_seen_at, last_seen_at, is_open)
            VALUES (:companyId, :externalId, :title, :location, :remoteType, :employmentType, :postedAt,
                    :applyUrl, :jdRaw, :jdHash, now(), now(), true)
            ON CONFLICT (company_id, jd_hash)
            DO UPDATE SET last_seen_at = now(), is_open = true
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
        Outcome outcome = jdbc.sql(UPSERT)
                .param("companyId", event.companyId())
                .param("externalId", event.externalId())
                .param("title", event.title().strip())
                .param("location", event.location())
                .param("remoteType", event.remoteType() == null ? null : event.remoteType().name())
                .param("employmentType", event.employmentType() == null ? null : event.employmentType().name())
                .param("postedAt", event.postedAt() == null ? null : Timestamp.from(event.postedAt()))
                .param("applyUrl", event.applyUrl())
                .param("jdRaw", event.jdRaw())
                .param("jdHash", jdHash)
                .query((rs, n) -> new Outcome(rs.getLong("id"), rs.getBoolean("inserted")))
                .single();

        // Unchanged JDs produce no downstream work: no re-extraction, no LLM spend.
        if (outcome.inserted()) {
            outbox.enqueue(Topics.JOBS_NORMALIZED, String.valueOf(outcome.jobId()), "job",
                    String.valueOf(outcome.jobId()), JobNormalized.TYPE,
                    new JobNormalized(outcome.jobId(), event.companyId(), jdHash));
        }
        return outcome;
    }
}
