package dev.abandoned.aigame.game.session.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 최신 턴 직전 게임 상태의 자동저장 엔티티 (game_autosave). */
@Entity
@Table(name = "game_autosave")
public class GameAutosave {

    @Id
    @Column(name = "session_id", length = 36)
    private String sessionId;

    @Column(nullable = false, columnDefinition = "longtext")
    private String state;

    @Column(nullable = false)
    private int turnNo;

    @Column(nullable = false)
    private int lastSeq;

    @Column(nullable = false)
    private long savedAt;

    protected GameAutosave() {}

    public GameAutosave(String sessionId, String state, int turnNo, int lastSeq) {
        this.sessionId = sessionId;
        this.state = state;
        this.turnNo = turnNo;
        this.lastSeq = lastSeq;
        this.savedAt = System.currentTimeMillis();
    }

    public String getSessionId() { return sessionId; }
    public String getState() { return state; }
    public int getTurnNo() { return turnNo; }
    public int getLastSeq() { return lastSeq; }
    public long getSavedAt() { return savedAt; }
}
