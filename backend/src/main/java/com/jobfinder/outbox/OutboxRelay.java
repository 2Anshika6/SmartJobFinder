package com.jobfinder.outbox;

import com.jobfinder.events.Topics;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Polls the outbox and publishes to Kafka. Delivery is at-least-once: a row is marked published only after the
 * broker acknowledged it, so a crash between send and commit re-sends it, and consumers are idempotent for
 * exactly that reason. Each batch claims at most the earliest unpublished event for a topic and key.
 */
@Slf4j
@Component
public class OutboxRelay {

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final long sendTimeoutMs;

    public OutboxRelay(OutboxEventRepository repository, KafkaTemplate<String, String> kafkaTemplate,
                       TransactionTemplate transactionTemplate,
                       @Value("${jobfit.outbox.relay.batch-size:100}") int batchSize,
                       @Value("${jobfit.outbox.relay.send-timeout-ms:10000}") long sendTimeoutMs) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = transactionTemplate;
        this.batchSize = batchSize;
        this.sendTimeoutMs = sendTimeoutMs;
    }

    @Scheduled(fixedDelayString = "${jobfit.outbox.relay.poll-interval-ms:500}")
    public void relay() {
        BatchOutcome outcome;
        do {
            outcome = transactionTemplate.execute(status -> publishBatch());
        } while (outcome != null && outcome.fullBatchPublished(batchSize));
    }

    record BatchOutcome(int claimed, int published) {
        boolean fullBatchPublished(int batchSize) {
            return claimed == batchSize && published == claimed;
        }
    }

    BatchOutcome publishBatch() {
        List<OutboxEvent> batch = repository.lockUnpublishedBatch(batchSize);
        if (batch.isEmpty()) {
            return new BatchOutcome(0, 0);
        }
        // Send the whole batch first so the producer can pipeline it, then confirm in order.
        List<CompletableFuture<SendResult<String, String>>> sends = batch.stream().map(this::send).toList();

        Instant now = Instant.now();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(sendTimeoutMs);
        int published = 0;
        for (int i = 0; i < batch.size(); i++) {
            OutboxEvent event = batch.get(i);
            try {
                sends.get(i).get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                event.setPublishedAt(now);
                published++;
            } catch (ExecutionException | TimeoutException e) {
                event.setAttempts(event.getAttempts() + 1);
                log.warn("Outbox event {} to {} failed (attempt {}), retrying next poll: {}", event.getId(),
                        event.getTopic(), event.getAttempts(), e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (published > 0) {
            log.debug("Outbox relay published {} of {} events", published, batch.size());
        }
        return new BatchOutcome(batch.size(), published);
    }

    private CompletableFuture<SendResult<String, String>> send(OutboxEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(event.getTopic(), event.getEventKey(), event.getPayloadJson());
        record.headers()
                .add(Topics.HEADER_EVENT_ID, event.getEventId().toString().getBytes(StandardCharsets.UTF_8))
                .add(Topics.HEADER_AGGREGATE_TYPE, event.getAggregateType().getBytes(StandardCharsets.UTF_8));
        if (event.getRunId() != null) {
            record.headers().add(Topics.HEADER_RUN_ID, event.getRunId().getBytes(StandardCharsets.UTF_8));
        }
        try {
            return kafkaTemplate.send(record);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
