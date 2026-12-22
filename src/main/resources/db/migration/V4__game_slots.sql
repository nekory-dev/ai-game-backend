-- A save slot is a full copy of a game: a session with slot = 1..10. Working games have no slot.
ALTER TABLE game_session ADD COLUMN slot INT NULL;
ALTER TABLE game_session ADD UNIQUE KEY uq_game_session_slot (user_id, slot);   -- NULLs (working games) never collide

-- The state before the latest turn of a game: "undo" and the autosave entry of the load screen.
CREATE TABLE game_autosave (
    session_id CHAR(36) NOT NULL PRIMARY KEY,
    state      LONGTEXT NOT NULL,
    turn_no    INT      NOT NULL,
    last_seq   INT      NOT NULL,        -- the last message that existed at that time; later ones are dropped by an undo
    saved_at   BIGINT   NOT NULL,
    CONSTRAINT fk_game_autosave_session FOREIGN KEY (session_id) REFERENCES game_session (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
