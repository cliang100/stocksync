ALTER TABLE users
    ADD COLUMN email_verified_at TIMESTAMPTZ,
    ADD COLUMN verification_token_hash VARCHAR(64) UNIQUE,
    ADD COLUMN verification_expires_at TIMESTAMPTZ;

-- Accounts made before verification existed keep working.
UPDATE users SET email_verified_at = COALESCE(created_at, NOW());
