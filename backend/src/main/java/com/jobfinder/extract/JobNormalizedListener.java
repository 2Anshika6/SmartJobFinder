package com.jobfinder.extract;

import com.jobfinder.events.EventParser;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.job.pipeline.JobNormalized;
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
 * Consumes {@code jobs.normalized}. Same non-blocking retry shape as {@link com.jobfinder.job.pipeline.JobDiscoveredListener}:
 * an ai-service outage or timeout retries (5m, then 1h) before landing on the DLQ; a malformed event or unknown
 * job id goes straight there.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JobNormalizedListener {

    private final EventParser parser;
    private final JdExtractionService extractionService;

    @RetryableTopic(
            attempts = "${jobfit.kafka.retry.attempts:3}",
            backoff = @Backoff(
                    delayExpression = "${jobfit.kafka.retry.initial-delay-ms:300000}",
                    multiplierExpression = "${jobfit.kafka.retry.multiplier:12}",
                    maxDelayExpression = "${jobfit.kafka.retry.max-delay-ms:3600000}"),
            numPartitions = "6",
            replicationFactor = "${jobfit.kafka.replication-factor:1}",
            retryTopicSuffix = Topics.RETRY_SUFFIX,
            dltTopicSuffix = Topics.DLQ_SUFFIX,
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
            exclude = InvalidEventException.class,
            traversingCauses = "true")
    @KafkaListener(id = "jd-extractor", topics = Topics.JOBS_NORMALIZED, groupId = "jobfit-jd-extractor")
    public void onJobNormalized(ConsumerRecord<String, String> record) {
        JobNormalized event = parser.parse(record.value(), JobNormalized.TYPE, JobNormalized.class);
        extractionService.extract(event);
        log.debug("{}-{}@{} -> extraction done for job {}", record.topic(), record.partition(), record.offset(),
                event.jobId());
    }

    @DltHandler
    public void onDeadLetter(ConsumerRecord<String, String> record) {
        try {
            extractionService.markFailed(parser.parse(record.value(), JobNormalized.TYPE, JobNormalized.class));
        } catch (InvalidEventException e) {
            log.warn("Could not associate malformed extraction event with a job");
        }
        log.error("Dead-lettered {}-{}@{} key={} error={}", record.topic(), record.partition(), record.offset(),
                record.key(), header(record, KafkaHeaders.EXCEPTION_MESSAGE, KafkaHeaders.DLT_EXCEPTION_MESSAGE));
    }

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
