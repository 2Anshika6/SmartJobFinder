-- Phase 8a needs the JD's responsibility bullets (already extracted by the ai-service in Phase 6, previously
-- discarded) to score responsibility overlap against the resume's bullets.
ALTER TABLE job ADD COLUMN responsibilities text[] NOT NULL DEFAULT '{}';
