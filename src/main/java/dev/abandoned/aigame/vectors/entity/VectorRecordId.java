package dev.abandoned.aigame.vectors.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

/** vectors 복합 키 (사용자 id + 게임 id + 벡터 id). */
@Embeddable
public class VectorRecordId implements Serializable {

    @Column(name = "user_id")
    private long userId;

    @Column(name = "game_id")
    private String gameId;

    @Column(name = "id")
    private String vectorId;

    protected VectorRecordId() {}

    public VectorRecordId(long userId, String gameId, String vectorId) {
        this.userId = userId;
        this.gameId = gameId;
        this.vectorId = vectorId;
    }

    public long getUserId() { return userId; }
    public String getGameId() { return gameId; }
    public String getVectorId() { return vectorId; }

    /**
     * [1] 사용자 id, 게임 id, 벡터 id 가 모두 같으면 동일 키로 판정
     */
    @Override public boolean equals(Object o) {
        return o instanceof VectorRecordId v && v.userId == userId && Objects.equals(v.gameId, gameId) && Objects.equals(v.vectorId, vectorId);
    }
    /**
     * [2] 세 키 값 기반 해시 계산
     */
    @Override public int hashCode() { return Objects.hash(userId, gameId, vectorId); }
}
