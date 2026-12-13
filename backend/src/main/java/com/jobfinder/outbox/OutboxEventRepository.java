package com.jobfinder.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /** Oldest unpublished first, served by the partial index ix_outbox_unpublished. */
    List<OutboxEvent> findTop100ByPublishedAtIsNullOrderByIdAsc();

    /**
     * Locks a batch for publishing. SKIP LOCKED lets several app instances run the relay at once: each claims
     * different rows instead of waiting on, or double-sending, the same ones. Must run inside a transaction.
     */
    @Query(value = """
            SELECT e.* FROM outbox e
            WHERE e.published_at IS NULL AND NOT EXISTS (
                SELECT 1 FROM outbox earlier
                WHERE earlier.published_at IS NULL AND earlier.id < e.id
                  AND earlier.topic = e.topic AND earlier.event_key = e.event_key
            )
            ORDER BY e.id
            LIMIT :limit
            FOR UPDATE OF e SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> lockUnpublishedBatch(@Param("limit") int limit);

    long countByPublishedAtIsNull();
}
