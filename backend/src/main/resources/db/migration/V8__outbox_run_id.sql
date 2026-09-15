-- Phase 12 distributed tracing: the pipeline_run this event traces back to, if any. Carried as a Kafka header
-- by the relay and restored into the consumer's MDC, so a scrape run's whole event chain (and its ai-service
-- calls) share one correlation id in the logs.
ALTER TABLE outbox ADD COLUMN run_id varchar(100);
