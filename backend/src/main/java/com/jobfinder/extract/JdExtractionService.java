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
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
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

    private final JobRepository jobRepository;
    private final JobTechRepository jobTechRepository;
    private final AiServiceClient aiServiceClient;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final OutboxWriter outbox;

    @Transactional
    public void extract(JobNormalized event) {
        Job job = jobRepository.findById(event.jobId())
                .orElseThrow(() -> new InvalidEventException("Unknown job " + event.jobId()));

        String cacheKey = cacheKey(event.jdHash());
        ExtractionResponse response = readCache(cacheKey).orElseGet(() -> {
            ExtractionResponse fresh = aiServiceClient.extract(job.getJdRaw());
            writeCache(cacheKey, fresh);
            return fresh;
        });

        int kept = persistSkills(job, response);
        job.setMinYoe(response.minYoe());
        job.setMaxYoe(response.maxYoe());
        job.setResponsibilities(response.responsibilities() == null ? List.of() : response.responsibilities());

        outbox.enqueue(Topics.JD_EXTRACTED, String.valueOf(job.getId()), "job", String.valueOf(job.getId()),
                JdExtracted.TYPE,
                new JdExtracted(job.getId(), job.getCompany().getId(), event.jdHash(), kept));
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
        return "jd:extract:" + jdHash + ":" + PROMPT_VERSION;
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
            redis.opsForValue().set(key, objectMapper.writeValueAsString(response), CACHE_TTL);
        } catch (JsonProcessingException e) {
            log.warn("Could not cache extraction result for {}: {}", key, e.toString());
        }
    }
}
