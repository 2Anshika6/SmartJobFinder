-- Signup no longer sends a code: password accounts are considered verified at creation, and Google accounts
-- were already verified by Google. email_verified_at stays (it's still set in both paths); the code-specific
-- columns are dead.
ALTER TABLE user_profile
    DROP COLUMN email_verification_id,
    DROP COLUMN email_verification_digest,
    DROP COLUMN email_verification_expires_at,
    DROP COLUMN email_verification_attempts;
