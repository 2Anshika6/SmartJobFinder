CREATE INDEX ix_outbox_unpublished_topic_key_id
    ON outbox (topic, event_key, id) WHERE published_at IS NULL;
