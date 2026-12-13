package com.jobfinder.resume;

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

/** Consumes {@code resume.tailor.requested}. An ai-service outage, timeout, or missing GEMINI_API_KEY
 *  (503) is retryable — the key may be configured before the next attempt; a malformed event or unknown
 *  variant/job goes straight to the DLQ. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResumeTailorRequestedListener {

    private final EventParser parser;
    private final ResumeTailorService tailorService;

    @RetryableTopic(
            attempts = "${jobfit.kafka.retry.attempts:3}",
            backoff = @Backoff(
                    delayExpression = "${jobfit.kafka.retry.initial-delay-ms:300000}",
                    multiplierExpression = "${jobfit.kafka.retry.multiplier:12}",
                    maxDelayExpression = "${jobfit.kafka.retry.max-delay-ms:3600000}"),
            numPartitions = "3",
            replicationFactor = "${jobfit.kafka.replication-factor:1}",
            retryTopicSuffix = Topics.RETRY_SUFFIX,
            dltTopicSuffix = Topics.DLQ_SUFFIX,
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
            exclude = InvalidEventException.class,
            traversingCauses = "true")
    @KafkaListener(id = "resume-tailor", topics = Topics.RESUME_TAILOR_REQUESTED, groupId = "jobfit-resume-tailor")
    public void onTailorRequested(ConsumerRecord<String, String> record) {
        ResumeTailorRequested event = parser.parse(record.value(), ResumeTailorRequested.TYPE, ResumeTailorRequested.class);
        tailorService.processTailoring(event.variantId(), event.jobId(), event.userId());
        log.debug("{}-{}@{} -> variant {} processed", record.topic(), record.partition(), record.offset(),
                event.variantId());
    }

    @DltHandler
    public void onDeadLetter(ConsumerRecord<String, String> record) {
        try {
            tailorService.failTailoring(parser.parse(record.value(), ResumeTailorRequested.TYPE,
                    ResumeTailorRequested.class));
        } catch (InvalidEventException e) {
            log.warn("Could not associate malformed tailoring event with a variant");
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
