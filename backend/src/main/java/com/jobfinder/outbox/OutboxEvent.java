package com.jobfinder.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * An event waiting to be published to Kafka. Saved in the same transaction as the business change it describes,
 * so the two can never disagree; the relay (Phase 2b) publishes it and stamps {@link #publishedAt}.
 */
@Entity
@Table(name = "outbox")
@Getter
@Setter
@NoArgsConstructor
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Travels in the Kafka message; consumers dedupe on it. */
    @Column(nullable = false, unique = true, updatable = false)
    private UUID eventId = UUID.randomUUID();

    @Column(nullable = false, length = 50)
    private String aggregateType;

    @Column(nullable = false, length = 100)
    private String aggregateId;

    @Column(nullable = false, length = 200)
    private String topic;

    /** Kafka partition key, e.g. company_id for jobs.discovered. */
    private String eventKey;

    /** Serialized event JSON, published verbatim. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String payloadJson;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    /** The pipeline_run this event traces back to (from MDC at enqueue time), or null outside any run. */
    @Column(length = 100)
    private String runId;
}
