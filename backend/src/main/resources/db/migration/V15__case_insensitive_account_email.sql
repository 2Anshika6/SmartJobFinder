-- Preserve every account if older versions allowed case-only duplicates.
-- Reserve their previous identities and require the operator to verify ownership before restoring login.
CREATE TABLE account_email_collision (
    user_id bigint PRIMARY KEY REFERENCES user_profile (id) ON DELETE CASCADE,
    previous_email varchar(320) NOT NULL
);

INSERT INTO account_email_collision (user_id, previous_email)
SELECT id, email FROM user_profile
WHERE lower(email) IN (SELECT lower(email) FROM user_profile GROUP BY lower(email) HAVING count(*) > 1);

UPDATE user_profile p
SET email = 'account-' || p.id || '-' || gen_random_uuid() || '@recovery.invalid',
    password_hash = NULL,
    is_operator = false
FROM account_email_collision collision WHERE p.id = collision.user_id;

CREATE UNIQUE INDEX uq_user_profile_email_ci ON user_profile (lower(email));
