package com.jobfinder.extract;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.job.pipeline.JobNormalized;
import com.jobfinder.outbox.OutboxWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Consumes {@code jobs.normalized}: gets skills for the job from the ai-service (Redis-cached by JD hash so an
 * unchanged JD costs nothing), keeps only the skills whose evidence quote is genuinely present in the JD — a
 * second claim-guard check, independent of the one the ai-service already applies — and publishes
 * {@code jd.extracted}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JdExtractionService {

    /** Must match {@code PROMPT_VERSION} in ai-service/app/extract.py: bumping either invalidates the cache. */
    static final int PROMPT_VERSION = 1;
    private static final Duration CACHE_TTL = Duration.ofDays(30);
    private static final Duration DEGRADED_CACHE_TTL = Duration.ofMinutes(5);

    private final JobRepository jobRepository;
    private final JobTechRepository jobTechRepository;
    private final AiServiceClient aiServiceClient;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final OutboxWriter outbox;
    private final JdbcClient jdbc;

    @Transactional
    public void extract(JobNormalized event) {
        Job job = jobRepository.findLockedById(event.jobId())
                .orElseThrow(() -> new InvalidEventException("Unknown job " + event.jobId()));
        if (!job.getJdHash().equals(event.jdHash())) {
            return;
        }

        String cacheKey = cacheKey(event.jdHash());
        ExtractionResponse response = readCache(cacheKey).orElseGet(() -> {
            ExtractionResponse fresh = aiServiceClient.extract(job.getJdRaw());
            writeCache(cacheKey, fresh);
            return fresh;
        });

        int kept = persistSkills(job, response);
        job.setJdExtractionMode(response.degraded() ? "DEGRADED" : response.llmUsed() ? "MODEL" : "TAXONOMY");
        job.setJdExtractionRetryAt(response.degraded() ? Instant.now().plus(Duration.ofMinutes(15)) : null);
        job.setMinYoe(response.minYoe());
        job.setMaxYoe(response.maxYoe());
        job.setResponsibilities(response.responsibilities() == null ? List.of() : response.responsibilities());

        outbox.enqueue(Topics.JD_EXTRACTED, String.valueOf(job.getId()), "job", String.valueOf(job.getId()),
                JdExtracted.TYPE,
                new JdExtracted(job.getId(), job.getCompany().getId(), event.jdHash(), kept));
    }

    @Scheduled(fixedDelayString = "${jobfit.extraction.retry-sweep-ms:60000}")
    @Transactional
    public void retryDegradedExtractions() {
        var ready = jdbc.sql("""
                WITH due AS (
                    SELECT id FROM job WHERE is_open AND jd_extraction_retry_at <= now()
                    ORDER BY jd_extraction_retry_at LIMIT 50 FOR UPDATE SKIP LOCKED
                )
                UPDATE job SET jd_extraction_retry_at = now() + interval '30 minutes'
                FROM due WHERE job.id = due.id RETURNING job.id, company_id, jd_hash
                """).query((rs, row) -> new JobNormalized(rs.getLong(1), rs.getLong(2), rs.getString(3))).list();
        for (JobNormalized job : ready) {
            String key = Long.toString(job.jobId());
            outbox.enqueue(Topics.JOBS_NORMALIZED, key, "job", key, JobNormalized.TYPE, job);
        }
    }

    @Transactional
    public void markFailed(JobNormalized event) {
        jobRepository.findLockedById(event.jobId())
                .filter(job -> event.jdHash().equals(job.getJdHash()) && "PENDING".equals(job.getJdExtractionMode()))
                .ifPresent(job -> job.setJdExtractionMode("FAILED"));
    }

    private int persistSkills(Job job, ExtractionResponse response) {
        jobTechRepository.deleteByJobId(job.getId());
        List<JobTech> kept = new ArrayList<>();
        for (ExtractionResponse.SkillHit hit : response.skills()) {
            if (!isGenuine(job.getJdRaw(), hit.evidenceSpan())) {
                log.warn("Dropping skill '{}' for job {}: evidence '{}' is not verbatim in the JD",
                        hit.skill(), job.getId(), hit.evidenceSpan());
                continue;
            }
            JobTech tech = new JobTech();
            tech.setJob(job);
            tech.setSkill(hit.skill());
            tech.setCategory(hit.category());
            tech.setRequirement(hit.requirement());
            tech.setConfidence(hit.confidence());
            tech.setEvidenceSpan(hit.evidenceSpan());
            kept.add(tech);
        }
        jobTechRepository.saveAll(kept);
        return kept.size();
    }

    /** The claim guard: an extracted skill only counts if its quote genuinely occurs in the source text. */
    private static boolean isGenuine(String jdRaw, String evidenceSpan) {
        return evidenceSpan != null && !evidenceSpan.isBlank()
                && jdRaw.toLowerCase(Locale.ROOT).contains(evidenceSpan.toLowerCase(Locale.ROOT));
    }

    private String cacheKey(String jdHash) {
        return "jd:extract:v2:" + jdHash + ":" + PROMPT_VERSION;
    }

    private Optional<ExtractionResponse> readCache(String key) {
        String cached = redis.opsForValue().get(key);
        if (cached == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(cached, ExtractionResponse.class));
        } catch (JsonProcessingException e) {
            log.warn("Corrupt extraction cache entry {} ignored: {}", key, e.toString());
            return Optional.empty();
        }
    }

    private void writeCache(String key, ExtractionResponse response) {
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(response),
                    response.degraded() ? DEGRADED_CACHE_TTL : CACHE_TTL);
        } catch (JsonProcessingException e) {
            log.warn("Could not cache extraction result for {}: {}", key, e.toString());
        }
    }
}
