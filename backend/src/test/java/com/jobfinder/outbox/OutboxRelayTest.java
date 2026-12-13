package com.jobfinder.outbox;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {
    @Mock OutboxEventRepository repository;
    @Mock KafkaTemplate<String, String> kafka;
    @Mock TransactionTemplate transactions;

    @Test
    void acknowledgesIndependentKeysEvenWhenAnEarlierSendFails() {
        OutboxEvent failed = event("first");
        OutboxEvent succeeded = event("second");
        when(repository.lockUnpublishedBatch(2)).thenReturn(List.of(failed, succeeded));
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>any())).thenAnswer(invocation -> {
            ProducerRecord<String, String> record = invocation.getArgument(0);
            if (record.key().equals("first")) {
                return CompletableFuture.failedFuture(new IllegalStateException("broker rejected record"));
            }
            return CompletableFuture.completedFuture(null);
        });

        var result = new OutboxRelay(repository, kafka, transactions, 2, 100).publishBatch();

        assertThat(result.published()).isOne();
        assertThat(failed.getAttempts()).isOne();
        assertThat(failed.getPublishedAt()).isNull();
        assertThat(succeeded.getPublishedAt()).isNotNull();
    }

    private static OutboxEvent event(String key) {
        var event = new OutboxEvent();
        event.setEventId(UUID.randomUUID());
        event.setTopic("example");
        event.setEventKey(key);
        event.setAggregateType("test");
        event.setPayloadJson("{}");
        return event;
    }
}
