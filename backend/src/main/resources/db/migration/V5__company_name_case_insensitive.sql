-- "Acme" and "ACME " are the same company. Names are trimmed by the application; uniqueness ignores case here,
-- so a re-import upserts instead of creating a near-duplicate.
ALTER TABLE company DROP CONSTRAINT uq_company_name;
CREATE UNIQUE INDEX uq_company_name_ci ON company (lower(name));
