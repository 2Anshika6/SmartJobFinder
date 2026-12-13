ALTER TABLE ats_scan ADD COLUMN master_id bigint REFERENCES resume_master (id) ON DELETE SET NULL;
ALTER TABLE ats_scan ADD COLUMN jd_hash varchar(64);

CREATE INDEX ix_ats_scan_baseline
    ON ats_scan (job_id, user_id, master_id, jd_hash, scanned_at DESC)
    WHERE phase = 'BEFORE';
