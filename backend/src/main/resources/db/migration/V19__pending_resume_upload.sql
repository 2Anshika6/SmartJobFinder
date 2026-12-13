CREATE TABLE pending_resume_upload (
    object_key text PRIMARY KEY,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '1 hour'
);
CREATE INDEX ix_resume_upload_expiry ON pending_resume_upload (expires_at);
