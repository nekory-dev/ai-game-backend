package dev.abandoned.aigame.game.session.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

/** game_message 복합 키 (세션 id + 순번). */
@Embeddable
public class GameMessageId implements Serializable {

    @Column(name = "session_id", length = 36)
    private String sessionId;

    @Column(name = "seq")
    private int seq;

    protected GameMessageId() {}

    public GameMessageId(String sessionId, int seq) {
        this.sessionId = sessionId;
        this.seq = seq;
    }

    public String getSessionId() { return sessionId; }
    public int getSeq() { return seq; }

    /**
     * [1] 세션 id 와 순번이 모두 같으면 동일 키로 판정
     */
    @Override public boolean equals(Object o) {
        return o instanceof GameMessageId m && m.seq == seq && Objects.equals(m.sessionId, sessionId);
    }
    /**
     * [2] 세션 id 와 순번 기반 해시 계산
     */
    @Override public int hashCode() { return Objects.hash(sessionId, seq); }
}
