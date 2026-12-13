ALTER TABLE career_source ADD COLUMN last_snapshot_run_id bigint;
ALTER TABLE job ADD COLUMN career_source_id bigint REFERENCES career_source (id);
ALTER TABLE job ADD COLUMN posting_key text;

-- Attribute existing scraped postings only where a company has a single approved automated source.
WITH single_source AS (
    SELECT company_id, min(id) AS source_id
    FROM career_source
    WHERE review_status = 'APPROVED' AND scrape_strategy <> 'MANUAL'
    GROUP BY company_id HAVING count(*) = 1
), ranked AS (
    SELECT j.id, s.source_id, row_number() OVER (
        PARTITION BY s.source_id, btrim(j.external_id) ORDER BY j.last_seen_at DESC, j.id DESC
    ) AS revision
    FROM job j JOIN single_source s ON s.company_id = j.company_id
    WHERE nullif(btrim(j.external_id), '') IS NOT NULL
)
UPDATE job j SET
    career_source_id = CASE WHEN ranked.revision = 1 THEN ranked.source_id END,
    posting_key = CASE WHEN ranked.revision = 1 THEN 'id:' || btrim(j.external_id) END,
    is_open = j.is_open AND ranked.revision = 1
FROM ranked WHERE j.id = ranked.id;

ALTER TABLE job DROP CONSTRAINT uq_job_company_jd_hash;
CREATE UNIQUE INDEX uq_job_manual_jd ON job (company_id, jd_hash) WHERE career_source_id IS NULL;
CREATE UNIQUE INDEX uq_job_source_posting ON job (career_source_id, posting_key);
