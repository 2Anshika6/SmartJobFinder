package com.jobfinder.job.pipeline;

import com.jobfinder.events.EventParser;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Consumes {@code jobs.discovered}. Failure handling is non-blocking: a failed record is moved to a delayed
 * retry topic and the partition carries on, so one bad posting never stalls the rest of that company's jobs.
 * <ul>
 *   <li>Transient failure (DB down, timeout): retry after 5 min, then 1 h, then DLQ.</li>
 *   <li>{@link InvalidEventException} (bad JSON, missing fields, unknown company): straight to DLQ.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JobDiscoveredListener {

    private final EventParser parser;
    private final JobNormalizer normalizer;

    @RetryableTopic(
            attempts = "${jobfit.kafka.retry.attempts:3}",
            backoff = @Backoff(
                    delayExpression = "${jobfit.kafka.retry.initial-delay-ms:300000}",
                    multiplierExpression = "${jobfit.kafka.retry.multiplier:12}",
                    maxDelayExpression = "${jobfit.kafka.retry.max-delay-ms:3600000}"),
            // Same partition count as the main topic, so a record keeps its partition (and key order) on retry.
            numPartitions = "6",
            replicationFactor = "${jobfit.kafka.replication-factor:1}",
            retryTopicSuffix = Topics.RETRY_SUFFIX,
            dltTopicSuffix = Topics.DLQ_SUFFIX,
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
            exclude = InvalidEventException.class,
            traversingCauses = "true")
    @KafkaListener(id = "job-normalizer", topics = Topics.JOBS_DISCOVERED, groupId = "jobfit-job-normalizer")
    public void onJobDiscovered(ConsumerRecord<String, String> record) {
        JobDiscovered event = parser.parse(record.value(), JobDiscovered.TYPE, JobDiscovered.class);
        JobNormalizer.Outcome outcome = normalizer.normalize(event);
        log.debug("{}-{}@{} -> job {} ({})", record.topic(), record.partition(), record.offset(), outcome.jobId(),
                outcome.inserted() ? "new" : "already known");
    }

    /** Terminal failures. Kept on the DLQ topic for inspection and replay; surfaced on the Runs screen later. */
    @DltHandler
    public void onDeadLetter(ConsumerRecord<String, String> record) {
        log.error("Dead-lettered {}-{}@{} key={} error={}", record.topic(), record.partition(), record.offset(),
                record.key(), header(record, KafkaHeaders.EXCEPTION_MESSAGE, KafkaHeaders.DLT_EXCEPTION_MESSAGE));
    }

    /** Retry topics write kafka_exception-* headers; a plain DeadLetterPublishingRecoverer writes kafka_dlt-*. */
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
