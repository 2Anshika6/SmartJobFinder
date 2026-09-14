package com.jobfinder.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

/** Turns a raw record value into a validated payload, or throws {@link InvalidEventException}. */
@Component
@RequiredArgsConstructor
public class EventParser {

    private final ObjectMapper objectMapper;
    private final Validator validator;

    public <T> T parse(String value, String expectedType, Class<T> payloadType) {
        if (value == null || value.isBlank()) {
            throw new InvalidEventException("Empty event value");
        }
        EventEnvelope envelope;
        T payload;
        try {
            envelope = objectMapper.readValue(value, EventEnvelope.class);
            if (envelope.eventId() == null || envelope.payload() == null) {
                throw new InvalidEventException("Envelope is missing eventId or payload");
            }
            if (!expectedType.equals(envelope.type())) {
                throw new InvalidEventException("Expected event type " + expectedType + " but got " + envelope.type());
            }
            payload = objectMapper.treeToValue(envelope.payload(), payloadType);
        } catch (JsonProcessingException e) {
            throw new InvalidEventException("Malformed " + expectedType + " event: " + e.getOriginalMessage(), e);
        }
        Set<ConstraintViolation<T>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            throw new InvalidEventException("Invalid " + expectedType + " event: " + violations.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage())
                    .sorted()
                    .collect(Collectors.joining(", ")));
        }
        return payload;
    }
}
