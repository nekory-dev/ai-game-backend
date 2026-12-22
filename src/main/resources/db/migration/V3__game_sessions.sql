-- Server-side game state. The server, not the browser, owns affinities, milestones, core data and the story so far;
-- the browser only gets a redacted view (what the player is allowed to know yet).
CREATE TABLE game_session (
    id             CHAR(36)    NOT NULL PRIMARY KEY,
    user_id        BIGINT      NOT NULL,
    salt           CHAR(16)    NOT NULL,         -- makes the opaque ids of hidden characters differ per session
    schema_version INT         NOT NULL,
    state          LONGTEXT    NOT NULL,         -- profile, core data, status, milestones, tier overrides, flags, cache refs (real values)
    turn_no        INT         NOT NULL DEFAULT 0,
    version        BIGINT      NOT NULL DEFAULT 0, -- optimistic lock: two tabs must not both play the same turn
    created_at     BIGINT      NOT NULL,
    updated_at     BIGINT      NOT NULL,
    INDEX idx_game_session_user (user_id, updated_at),
    CONSTRAINT fk_game_session_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- The whole story with real text; redaction happens when it is read, never when it is stored.
CREATE TABLE game_message (
    session_id      CHAR(36)    NOT NULL,
    seq             INT         NOT NULL,
    role            VARCHAR(16) NOT NULL,        -- user | model
    content         LONGTEXT    NOT NULL,
    thinking        LONGTEXT    NULL,
    status_thinking LONGTEXT    NULL,
    status          LONGTEXT    NULL,            -- GameStatus snapshot after this message (model messages)
    usage_info      TEXT        NULL,
    is_error        BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at      BIGINT      NOT NULL,
    PRIMARY KEY (session_id, seq),
    CONSTRAINT fk_game_message_session FOREIGN KEY (session_id) REFERENCES game_session (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- Easter egg unlocks belong to the account (affinity 1000 reached in any game), not to one save slot.
CREATE TABLE user_unlock (
    user_id    BIGINT      NOT NULL,
    unlock_key VARCHAR(32) NOT NULL,             -- EASTER_EGG_NOA | EASTER_EGG_ROWAN
    created_at BIGINT      NOT NULL,
    PRIMARY KEY (user_id, unlock_key),
    CONSTRAINT fk_user_unlock_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
