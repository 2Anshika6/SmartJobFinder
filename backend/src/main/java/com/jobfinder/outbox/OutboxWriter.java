package com.jobfinder.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.events.EventEnvelope;
import com.jobfinder.events.Topics;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * The only way application code publishes an event. It writes an outbox row instead of calling Kafka, and it
 * refuses to run outside a transaction ({@code MANDATORY}): the row must commit or roll back together with the
 * business change it announces. {@link OutboxRelay} does the actual send.
 */
@Component
@RequiredArgsConstructor
public class OutboxWriter {

    public static final int SCHEMA_VERSION = 1;

    private final OutboxEventRepository repository;
    private final ObjectMapper objectMapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent enqueue(String topic, String key, String aggregateType, String aggregateId, String eventType,
                               Object payload) {
        OutboxEvent event = new OutboxEvent();
        event.setTopic(topic);
        event.setEventKey(key);
        event.setAggregateType(aggregateType);
        event.setAggregateId(aggregateId);
        event.setRunId(MDC.get(Topics.MDC_RUN_ID));
        EventEnvelope envelope = new EventEnvelope(event.getEventId(), eventType, SCHEMA_VERSION, Instant.now(),
                objectMapper.valueToTree(payload));
        try {
            event.setPayloadJson(objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Event payload is not serializable: " + eventType, e);
        }
        return repository.save(event);
    }
}
