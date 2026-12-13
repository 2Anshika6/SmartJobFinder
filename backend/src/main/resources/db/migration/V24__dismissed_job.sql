-- Per-user "not interested" hide, separate from closing a job (scrapers do that) or applying to one (that's
-- JobApplication). Dismissing never deletes or alters the job row itself - it only hides it from this one
-- user's own feed.
CREATE TABLE dismissed_job (
    id BIGSERIAL PRIMARY KEY,
    job_id BIGINT NOT NULL REFERENCES job(id),
    user_id BIGINT NOT NULL REFERENCES user_profile(id),
    dismissed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (job_id, user_id)
);

CREATE INDEX idx_dismissed_job_user ON dismissed_job(user_id);
