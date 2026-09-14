package com.jobfinder.match;

import com.jobfinder.events.EventParser;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.extract.JdExtracted;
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

/** Consumes {@code jd.extracted}: one job's skills changed, so its fit score against every user is stale. */
@Slf4j
@Component
@RequiredArgsConstructor
public class JdExtractedListener {

    private final EventParser parser;
    private final MatchingService matchingService;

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
    @KafkaListener(id = "matcher-jd", topics = Topics.JD_EXTRACTED, groupId = "jobfit-matcher-jd")
    public void onJdExtracted(ConsumerRecord<String, String> record) {
        JdExtracted event = parser.parse(record.value(), JdExtracted.TYPE, JdExtracted.class);
        matchingService.recomputeForJob(event.jobId());
        log.debug("{}-{}@{} -> match recomputed for job {}", record.topic(), record.partition(), record.offset(),
                event.jobId());
    }

    @DltHandler
    public void onDeadLetter(ConsumerRecord<String, String> record) {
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
