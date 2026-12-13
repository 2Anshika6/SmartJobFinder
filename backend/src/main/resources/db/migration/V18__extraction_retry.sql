ALTER TABLE job ADD COLUMN jd_extraction_retry_at timestamptz;
ALTER TABLE job ADD COLUMN jd_extraction_mode varchar(16);
CREATE INDEX ix_job_extraction_retry ON job (jd_extraction_retry_at)
    WHERE jd_extraction_retry_at IS NOT NULL AND is_open;
