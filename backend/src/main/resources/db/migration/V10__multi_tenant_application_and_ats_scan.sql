-- Both tables were built single-user: application has no owner at all, and a "master resume" ats_scan is keyed
-- only by job_id, so two different accounts scanning the same job's master would silently share one row. Real
-- multi-tenancy needs an owner on each. Existing rows predate any account that could own them (this app had no
-- login until now) and are dev/test data, so they're dropped rather than guessed at.
DELETE FROM application;
ALTER TABLE application ADD COLUMN user_id bigint NOT NULL REFERENCES user_profile (id) ON DELETE CASCADE;
ALTER TABLE application DROP CONSTRAINT uq_application_job;
ALTER TABLE application ADD CONSTRAINT uq_application_job_user UNIQUE (job_id, user_id);

DELETE FROM ats_scan;
ALTER TABLE ats_scan ADD COLUMN user_id bigint NOT NULL REFERENCES user_profile (id) ON DELETE CASCADE;
-- Replaces ix_ats_scan_job: still covers job_id-only lookups (its leading column) and adds user scoping.
DROP INDEX ix_ats_scan_job;
CREATE INDEX ix_ats_scan_job_user ON ats_scan (job_id, user_id);
