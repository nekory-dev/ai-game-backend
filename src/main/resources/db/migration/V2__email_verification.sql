-- Email verification: an account can log in only after it clicked the link in the mail.
ALTER TABLE users ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE;
-- accounts that existed before verification was introduced stay usable
UPDATE users SET email_verified = TRUE;

-- Only the SHA-256 of the token is stored; the raw token exists only in the mail.
CREATE TABLE email_verifications (
    token_hash CHAR(64) NOT NULL PRIMARY KEY,
    user_id    BIGINT   NOT NULL,
    expires_at BIGINT   NOT NULL,
    created_at BIGINT   NOT NULL,
    INDEX idx_email_verifications_user (user_id),
    CONSTRAINT fk_email_verifications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
