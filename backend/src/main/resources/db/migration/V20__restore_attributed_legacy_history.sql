-- Rows archived before V10 can be restored when the linked variant identifies their owner and job.
-- Leave ownerless records in the archive for verified operator reconciliation.
DO $$
BEGIN
    IF to_regclass('legacy_v9_application') IS NOT NULL THEN
        INSERT INTO application (id, job_id, variant_id, status, applied_at, notes, created_at, user_id)
        SELECT a.id, a.job_id, a.variant_id, a.status, a.applied_at, a.notes, a.created_at, m.user_id
        FROM legacy_v9_application a
        JOIN resume_variant v ON v.id = a.variant_id AND v.job_id = a.job_id
        JOIN resume_master m ON m.id = v.master_id
        ON CONFLICT DO NOTHING;
    END IF;

    IF to_regclass('legacy_v9_ats_scan') IS NOT NULL THEN
        INSERT INTO ats_scan (id, job_id, resume_ref, variant_id, phase, total_score, subscores_json,
                              missing_keywords, warnings, scorer_version, scanned_at, user_id, master_id)
        SELECT s.id, s.job_id, s.resume_ref, s.variant_id, s.phase, s.total_score, s.subscores_json,
               s.missing_keywords, s.warnings, s.scorer_version, s.scanned_at, m.user_id, m.id
        FROM legacy_v9_ats_scan s
        JOIN resume_variant v ON v.id = s.variant_id AND v.job_id = s.job_id
        JOIN resume_master m ON m.id = v.master_id
        ON CONFLICT DO NOTHING;
    END IF;
END $$;
