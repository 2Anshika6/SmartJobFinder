package com.jobfinder.extract;

import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.events.EventEnvelope;
import com.jobfinder.events.Topics;
import com.jobfinder.job.Job;
import com.jobfinder.job.JdHasher;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.job.pipeline.JobNormalized;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Phase 6: extraction against a local fake of the ai-service /extract endpoint. Proves the full
 * jobs.normalized -> ai-service -> job_tech / job.min_yoe -> jd.extracted chain, the claim guard (a
 * hallucinated skill whose quote isn't in the JD is dropped even though the ai-service already filters —
 * defense in depth), and the Redis cache (a second extraction of the same content never calls the server again).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JdExtractionTest {

    // Generous: by the time this class runs, the shared Kafka container may already be carrying several other
    // test classes' consumer groups, and a rebalance for this class's listener can take a while under that load.
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    static final HttpServer SERVER;
    static final AtomicInteger EXTRACT_CALLS = new AtomicInteger();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/extract", JdExtractionTest::handleExtract);
        SERVER.start();
    }

    @DynamicPropertySource
    static void aiServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("jobfit.ai-service.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired JdExtractionService extractionService;
    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired JobTechRepository jobTechRepository;
    @Autowired StringRedisTemplate redis;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TransactionTemplate tx;
    @Autowired ObjectMapper objectMapper;

    @Test
    void extractsPersistsAndCaches() throws Exception {
        String jd = "We need Java and Kafka. 3-5 years experience. " + UUID.randomUUID();
        Job job = job(jd);
        int callsBefore = EXTRACT_CALLS.get();

        extractionService.extract(new JobNormalized(job.getId(), job.getCompany().getId(), job.getJdHash()));

        List<JobTech> skills = jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(job.getId());
        assertThat(skills).extracting(JobTech::getSkill).containsExactlyInAnyOrder("Java", "Kafka");
        // The hallucinated "Rust" skill (evidence not in the JD) never made it in.
        assertThat(skills).extracting(JobTech::getSkill).doesNotContain("Rust");

        Job reloaded = jobs.findById(job.getId()).orElseThrow();
        assertThat(reloaded.getMinYoe()).isEqualTo((short) 3);
        assertThat(reloaded.getMaxYoe()).isEqualTo((short) 5);

        assertThat(EXTRACT_CALLS.get()).isEqualTo(callsBefore + 1);
        assertThat(redis.opsForValue().get("jd:extract:" + job.getJdHash() + ":1")).isNotNull();

        // Same content again (a re-scrape that found the identical JD): served from cache, server not hit again.
        extractionService.extract(new JobNormalized(job.getId(), job.getCompany().getId(), job.getJdHash()));
        assertThat(EXTRACT_CALLS.get()).isEqualTo(callsBefore + 1);
        assertThat(jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(job.getId())).hasSize(2); // not duplicated
    }

    @Test
    void listenerConsumesJobsNormalizedAndPublishesJdExtracted() throws Exception {
        String jd = "We need Java and Kafka. 3-5 years experience. " + UUID.randomUUID();
        Job job = job(jd);
        JobNormalized event = new JobNormalized(job.getId(), job.getCompany().getId(), job.getJdHash());
        String value = objectMapper.writeValueAsString(
                new EventEnvelope(UUID.randomUUID(), JobNormalized.TYPE, 1, Instant.now(),
                        objectMapper.valueToTree(event)));

        kafka.send(Topics.JOBS_NORMALIZED, String.valueOf(job.getId()), value).get(10, TimeUnit.SECONDS);

        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(job.getId())).isNotEmpty());
    }

    private Job job(String jd) {
        return tx.execute(status -> {
            Company company = new Company();
            company.setName("Extract Test Co " + UUID.randomUUID());
            company = companies.save(company);

            Job job = new Job();
            job.setCompany(company);
            job.setTitle("Backend Engineer");
            job.setJdRaw(jd);
            job.setJdHash(JdHasher.hash(jd));
            return jobs.saveAndFlush(job);
        });
    }

    /** Always returns the same canned extraction: Java + Kafka (real, quoted from the request) plus a
     *  hallucinated Rust claim whose evidence_span is never in the request body, to prove the claim guard. */
    private static void handleExtract(HttpExchange ex) throws IOException {
        EXTRACT_CALLS.incrementAndGet();
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        String body = """
                {"minYoe": 3, "maxYoe": 5, "llmUsed": true, "promptVersion": 1,
                 "responsibilities": ["Build backend services"],
                 "skills": [
                   {"skill": "Java", "category": "LANGUAGE", "requirement": "REQUIRED", "confidence": 1.0,
                    "evidenceSpan": "Java", "source": "TAXONOMY"},
                   {"skill": "Kafka", "category": "TOOL", "requirement": "REQUIRED", "confidence": 1.0,
                    "evidenceSpan": "Kafka", "source": "TAXONOMY"},
                   {"skill": "Rust", "category": "LANGUAGE", "requirement": "PREFERRED", "confidence": 0.7,
                    "evidenceSpan": "deep Rust expertise", "source": "LLM"}
                 ]}
                """;
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
        ex.close();
    }
}
