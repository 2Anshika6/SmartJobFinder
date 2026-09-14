package com.jobfinder.match;

import com.jobfinder.events.EventParser;
import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.profile.ProfileUpdated;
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

/** Consumes {@code profile.updated}: the user's profile or skills changed, so every open job's fit score for
 *  them is stale — a full recompute. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfileUpdatedListener {

    private final EventParser parser;
    private final MatchingService matchingService;

    @RetryableTopic(
            attempts = "${jobfit.kafka.retry.attempts:3}",
            backoff = @Backoff(
                    delayExpression = "${jobfit.kafka.retry.initial-delay-ms:300000}",
                    multiplierExpression = "${jobfit.kafka.retry.multiplier:12}",
                    maxDelayExpression = "${jobfit.kafka.retry.max-delay-ms:3600000}"),
            numPartitions = "1",
            replicationFactor = "${jobfit.kafka.replication-factor:1}",
            retryTopicSuffix = Topics.RETRY_SUFFIX,
            dltTopicSuffix = Topics.DLQ_SUFFIX,
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
            exclude = InvalidEventException.class,
            traversingCauses = "true")
    @KafkaListener(id = "matcher-profile", topics = Topics.PROFILE_UPDATED, groupId = "jobfit-matcher-profile")
    public void onProfileUpdated(ConsumerRecord<String, String> record) {
        ProfileUpdated event = parser.parse(record.value(), ProfileUpdated.TYPE, ProfileUpdated.class);
        int scored = matchingService.recomputeForUser(event.userId());
        log.debug("{}-{}@{} -> {} matches recomputed for user {}", record.topic(), record.partition(),
                record.offset(), scored, event.userId());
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
