package com.jobfinder.job;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JdHasherTest {

    @Test
    void formattingChangesDoNotChangeTheHash() {
        assertThat(JdHasher.hash("Java\n\n  and   Kafka "))
                .isEqualTo(JdHasher.hash("java and kafka"))
                .hasSize(64);
    }

    @Test
    void contentChangesDoChangeTheHash() {
        assertThat(JdHasher.hash("Java and Kafka")).isNotEqualTo(JdHasher.hash("Java and RabbitMQ"));
    }
}
