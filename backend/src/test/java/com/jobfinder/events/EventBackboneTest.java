package com.jobfinder.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.SharedContainers;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.JdHasher;
import com.jobfinder.job.RemoteType;
import com.jobfinder.job.pipeline.JobDiscovered;
import com.jobfinder.outbox.OutboxEvent;
import com.jobfinder.outbox.OutboxEventRepository;
import com.jobfinder.outbox.OutboxWriter;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Phase 2b acceptance: an event flows outbox -> Kafka -> consumer -> DB -> outbox -> Kafka; a poisoned message is
 * dead-lettered without blocking its partition; a duplicate delivery yields exactly one job row.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        "jobfit.kafka.retry.initial-delay-ms=200",
        "jobfit.kafka.retry.multiplier=2",
        "jobfit.kafka.retry.max-delay-ms=1000",
        "jobfit.outbox.relay.poll-interval-ms=100"})
@Import(TestcontainersConfiguration.class)
class EventBackboneTest {
    @org.junit.jupiter.api.AfterAll
    static void stopKafkaListeners(@Autowired org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners) {
        listeners.stop();
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @Autowired OutboxWriter outboxWriter;
    @Autowired OutboxEventRepository outbox;
    @Autowired CompanyRepository companies;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void eventFlowsFromOutboxThroughConsumerIntoDbAndOnToTheNextTopic() throws Exception {
        Company company = company();
        String jd = "Build event-driven services with Kafka. " + UUID.randomUUID();

        // Producer side: the only way app code publishes is an outbox row inside a transaction.
        tx.executeWithoutResult(s -> outboxWriter.enqueue(Topics.JOBS_DISCOVERED, company.getId().toString(),
                "company", company.getId().toString(), JobDiscovered.TYPE, discovered(company, jd)));

        long jobId = awaitJobId(company.getId(), jd);

        // The consumer's follow-up event went through the outbox too, and the relay published it.
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(normalizedOutboxRows(jobId))
                .singleElement().satisfies(e -> assertThat(e.getPublishedAt()).isNotNull()));

        try (Consumer<String, String> consumer = consumer(Topics.JOBS_NORMALIZED)) {
            ConsumerRecord<String, String> record = pollUntil(consumer, r -> String.valueOf(jobId).equals(r.key()));
            JsonNode envelope = objectMapper.readTree(record.value());
            assertThat(envelope.path("type").asText()).isEqualTo("JobNormalized");
            assertThat(envelope.path("payload").path("jobId").asLong()).isEqualTo(jobId);
            assertThat(envelope.path("payload").path("jdHash").asText()).isEqualTo(JdHasher.hash(jd));
            assertThat(header(record, Topics.HEADER_EVENT_ID)).isEqualTo(envelope.path("eventId").asText());
        }
    }

    @Test
    void duplicateDeliveryProducesExactlyOneRowAndOneFollowUpEvent() throws Exception {
        Company company = company();
        String jd = "Duplicate delivery check " + UUID.randomUUID();
        String value = envelope(discovered(company, jd));

        // Same record delivered three times, as Kafka may do after a rebalance or producer retry.
        for (int i = 0; i < 3; i++) {
            kafka.send(Topics.JOBS_DISCOVERED, company.getId().toString(), value).get(10, TimeUnit.SECONDS);
        }
        long jobId = awaitJobId(company.getId(), jd);

        // Give the later copies time to be consumed, then prove they changed nothing.
        String marker = "after-duplicates " + UUID.randomUUID();
        kafka.send(Topics.JOBS_DISCOVERED, company.getId().toString(), envelope(discovered(company, marker)))
                .get(10, TimeUnit.SECONDS);
        awaitJobId(company.getId(), marker);

        assertThat(jobRowCount(company.getId(), jd)).isEqualTo(1);
        assertThat(normalizedOutboxRows(jobId)).hasSize(1);
    }

    @Test
    void poisonedMessageGoesToDlqWithoutBlockingItsPartition() throws Exception {
        Company company = company();
        String key = company.getId().toString(); // same key => same partition as the good message below
        String poison = "{\"not\": \"an envelope\", \"marker\": \"" + UUID.randomUUID() + "\"";
        String unknownCompany = envelope(new JobDiscovered(Long.MAX_VALUE, null, "Ghost", null, null, null, null,
                null, "Company does not exist " + UUID.randomUUID()));
        String goodJd = "Arrives after the poison " + UUID.randomUUID();

        kafka.send(Topics.JOBS_DISCOVERED, key, poison).get(10, TimeUnit.SECONDS);
        kafka.send(Topics.JOBS_DISCOVERED, key, unknownCompany).get(10, TimeUnit.SECONDS);
        kafka.send(Topics.JOBS_DISCOVERED, key, envelope(discovered(company, goodJd))).get(10, TimeUnit.SECONDS);

        // The good message behind two bad ones on the same partition is processed.
        awaitJobId(company.getId(), goodJd);

        try (Consumer<String, String> consumer = consumer(Topics.JOBS_DISCOVERED + Topics.DLQ_SUFFIX)) {
            List<ConsumerRecord<String, String>> dead = new ArrayList<>();
            await().atMost(TIMEOUT).untilAsserted(() -> {
                KafkaTestUtils.getRecords(consumer, Duration.ofMillis(500)).forEach(dead::add);
                assertThat(dead).extracting(ConsumerRecord::value).contains(poison, unknownCompany);
            });
            ConsumerRecord<String, String> deadPoison =
                    dead.stream().filter(r -> r.value().equals(poison)).findFirst().orElseThrow();
            // Retry-topic dead-lettering uses the kafka_exception-* / kafka_original-* header family.
            assertThat(header(deadPoison, KafkaHeaders.EXCEPTION_CAUSE_FQCN, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN))
                    .contains("InvalidEventException");
            assertThat(header(deadPoison, KafkaHeaders.ORIGINAL_TOPIC, KafkaHeaders.DLT_ORIGINAL_TOPIC))
                    .isEqualTo(Topics.JOBS_DISCOVERED);
        }
    }

    @Test
    void runIdPropagatesFromOutboxThroughTheWholeConsumerChain() throws Exception {
        Company company = company();
        String jd = "Distributed tracing check " + UUID.randomUUID();
        String runId = "run-" + UUID.randomUUID();

        // Phase 12: the same pattern JobScrapeService uses for a real scrape run — MDC set once around the
        // whole synchronous unit of work, picked up by OutboxWriter with no call site having to pass it.
        MDC.put(Topics.MDC_RUN_ID, runId);
        try {
            tx.executeWithoutResult(s -> outboxWriter.enqueue(Topics.JOBS_DISCOVERED, company.getId().toString(),
                    "company", company.getId().toString(), JobDiscovered.TYPE, discovered(company, jd)));
        } finally {
            MDC.remove(Topics.MDC_RUN_ID);
        }

        long jobId = awaitJobId(company.getId(), jd);

        try (Consumer<String, String> consumer = consumer(Topics.JOBS_NORMALIZED)) {
            ConsumerRecord<String, String> record = pollUntil(consumer, r -> String.valueOf(jobId).equals(r.key()));
            // JobDiscoveredListener's RecordInterceptor restored runId into MDC from the jobs.discovered
            // record it consumed; JobNormalizer's own outbox.enqueue() picked it back up from there.
            assertThat(header(record, Topics.HEADER_RUN_ID)).isEqualTo(runId);
        }
    }

    @Test
    void outboxWriterRefusesToRunOutsideATransaction() {
        assertThatThrownBy(() -> outboxWriter.enqueue(Topics.JOBS_DISCOVERED, "k", "company", "1",
                JobDiscovered.TYPE, Map.of()))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private Company company() {
        Company c = new Company();
        c.setName("Event Test Co " + UUID.randomUUID());
        return companies.saveAndFlush(c);
    }

    private static JobDiscovered discovered(Company company, String jd) {
        return new JobDiscovered(company.getId(), "ext-" + UUID.randomUUID(), "Backend Engineer", "Bengaluru",
                RemoteType.HYBRID, null, Instant.parse("2026-09-01T00:00:00Z"), "https://example.com/apply", jd);
    }

    private String envelope(Object payload) throws Exception {
        return objectMapper.writeValueAsString(new EventEnvelope(UUID.randomUUID(), JobDiscovered.TYPE, 1,
                Instant.now(), objectMapper.valueToTree(payload)));
    }

    private long awaitJobId(long companyId, String jd) {
        return await().atMost(TIMEOUT).until(() -> jdbc.sql("SELECT id FROM job WHERE company_id = ? AND jd_hash = ?")
                .params(companyId, JdHasher.hash(jd)).query(Long.class).optional(), Optional::isPresent).orElseThrow();
    }

    private int jobRowCount(long companyId, String jd) {
        return jdbc.sql("SELECT count(*) FROM job WHERE company_id = ? AND jd_hash = ?")
                .params(companyId, JdHasher.hash(jd)).query(Integer.class).single();
    }

    private List<OutboxEvent> normalizedOutboxRows(long jobId) {
        return outbox.findAll().stream()
                .filter(e -> e.getTopic().equals(Topics.JOBS_NORMALIZED) && e.getAggregateId().equals(String.valueOf(jobId)))
                .toList();
    }

    private Consumer<String, String> consumer(String topic) {
        Map<String, Object> props = KafkaTestUtils.consumerProps(SharedContainers.kafkaBootstrapServers(),
                "test-" + UUID.randomUUID(), "false");
        Consumer<String, String> consumer =
                new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), new StringDeserializer()).createConsumer();
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    private static ConsumerRecord<String, String> pollUntil(Consumer<String, String> consumer,
                                                            java.util.function.Predicate<ConsumerRecord<String, String>> match) {
        List<ConsumerRecord<String, String>> seen = new ArrayList<>();
        await().atMost(TIMEOUT).until(() -> {
            KafkaTestUtils.getRecords(consumer, Duration.ofMillis(500)).forEach(seen::add);
            return seen.stream().anyMatch(match);
        });
        return seen.stream().filter(match).findFirst().orElseThrow();
    }

    /** First header present among {@code names}. */
    private static String header(ConsumerRecord<?, ?> record, String... names) {
        for (String name : names) {
            Header header = record.headers().lastHeader(name);
            if (header != null) {
                return new String(header.value(), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
