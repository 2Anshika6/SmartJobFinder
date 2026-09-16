-- One account per person (JWT auth). Nullable: pre-existing dev profiles created before login existed have no
-- password and simply can't log in again — there's no secure way to retroactively invent one for them.
ALTER TABLE user_profile ADD COLUMN password_hash varchar(200);
