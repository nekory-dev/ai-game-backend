-- MySQL 8.4 / InnoDB, utf8mb4.
CREATE TABLE users (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    -- Stored trimmed + lowercased by the application; the case-insensitive collation also makes uniqueness case-insensitive.
    email         VARCHAR(254) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(32)  NOT NULL DEFAULT 'player',
    created_at    BIGINT       NOT NULL,
    CONSTRAINT uq_users_email UNIQUE (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE saves (
    user_id    BIGINT   NOT NULL,
    slot       INT      NOT NULL,           -- -1 = autosave
    data       LONGTEXT NOT NULL,           -- SaveData JSON, stored verbatim (exact client string)
    updated_at BIGINT   NOT NULL,
    PRIMARY KEY (user_id, slot),
    CONSTRAINT fk_saves_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE vectors (
    user_id   BIGINT       NOT NULL,
    -- Exact, case-sensitive, NO PAD comparison like JS string equality.
    game_id   VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    id        VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    role      VARCHAR(16)  NOT NULL,
    content   MEDIUMTEXT   NOT NULL,
    embedding BLOB         NOT NULL,        -- int8 quantized, <= 8192 bytes
    scale     DOUBLE       NOT NULL,
    `timestamp` BIGINT     NOT NULL,
    PRIMARY KEY (user_id, game_id, id),
    CONSTRAINT fk_vectors_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
