ALTER TABLE user_profile
    ADD COLUMN email_verified_at timestamptz,
    ADD COLUMN email_verification_id uuid UNIQUE,
    ADD COLUMN email_verification_digest varchar(64),
    ADD COLUMN email_verification_expires_at timestamptz,
    ADD COLUMN email_verification_attempts integer NOT NULL DEFAULT 0;
