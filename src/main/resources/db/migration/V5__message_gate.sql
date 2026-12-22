-- What the player had unlocked at the END of the turn that produced a message: the plain-text export masks each message with
-- the gate of its own turn (the chat on screen keeps using the current one). Older rows have none and fall back to their status snapshot.
ALTER TABLE game_message ADD COLUMN gate_json TEXT NULL;
