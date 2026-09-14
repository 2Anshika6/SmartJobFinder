package com.jobfinder.events;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Wire format of every event. {@code eventId} is stable across redeliveries and is the consumer-side dedup key;
 * {@code schemaVersion} lets a consumer handle old and new shapes during a rollout. Unknown fields are ignored.
 */
public record EventEnvelope(UUID eventId, String type, int schemaVersion, Instant occurredAt, JsonNode payload) {
}
