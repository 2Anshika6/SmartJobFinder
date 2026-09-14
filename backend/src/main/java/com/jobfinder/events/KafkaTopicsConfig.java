package com.jobfinder.events;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

import static com.jobfinder.events.Topics.JD_EXTRACTED;
import static com.jobfinder.events.Topics.JOBS_DISCOVERED;
import static com.jobfinder.events.Topics.JOBS_NORMALIZED;
import static com.jobfinder.events.Topics.MATCH_COMPUTED;
import static com.jobfinder.events.Topics.PROFILE_UPDATED;
import static com.jobfinder.events.Topics.RESUME_TAILOR_COMPLETED;
import static com.jobfinder.events.Topics.RESUME_TAILOR_REQUESTED;

/**
 * Topics as code: KafkaAdmin creates any that are missing at startup and leaves existing ones alone.
 * Partition counts cap consumer parallelism per topic; 6 leaves room to scale the heavy stages.
 */
@Configuration
public class KafkaTopicsConfig {

    @Bean
    KafkaAdmin.NewTopics jobfitTopics(@Value("${jobfit.kafka.replication-factor:1}") int replicas) {
        return new KafkaAdmin.NewTopics(
                topic(JOBS_DISCOVERED, 6, replicas),
                topic(JOBS_NORMALIZED, 6, replicas),
                topic(JD_EXTRACTED, 6, replicas),
                topic(PROFILE_UPDATED, 1, replicas),
                topic(MATCH_COMPUTED, 3, replicas),
                topic(RESUME_TAILOR_REQUESTED, 3, replicas),
                topic(RESUME_TAILOR_COMPLETED, 3, replicas));
    }

    private static NewTopic topic(String name, int partitions, int replicas) {
        return TopicBuilder.name(name).partitions(partitions).replicas(replicas)
                .config("retention.ms", String.valueOf(7L * 24 * 60 * 60 * 1000))
                .build();
    }
}
