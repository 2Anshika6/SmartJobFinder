-- Jobs saved before manual extraction became transactional can have no extraction event or skills.
UPDATE job j
SET jd_extraction_mode = 'PENDING', jd_extraction_retry_at = now()
WHERE j.is_open AND j.jd_extraction_mode IS NULL
  AND NOT EXISTS (SELECT 1 FROM job_tech t WHERE t.job_id = j.id)
  AND NOT EXISTS (
      SELECT 1 FROM outbox e
      WHERE e.event_key = j.id::text AND e.topic IN ('jobs.normalized', 'jd.extracted')
  );
