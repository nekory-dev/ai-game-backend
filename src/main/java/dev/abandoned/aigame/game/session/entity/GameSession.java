package dev.abandoned.aigame.game.session.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** 게임 세션 엔티티 (game_session). state 는 가려지지 않은 실제 게임 상태 JSON. */
@Entity
@Table(name = "game_session")
public class GameSession {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false)
    private long userId;

    @Column(nullable = false, length = 16)
    private String salt;

    @Column(nullable = false)
    private int schemaVersion;

    @Column(nullable = false, columnDefinition = "longtext")
    private String state;

    @Column(nullable = false)
    private int turnNo;

    /** 낙관적 락: 그 사이 변경된 세션 저장은 덮어쓰지 않고 실패한다. */
    @Version
    private long version;

    /** 수동 저장 슬롯 번호 (1~10). 진행 중인 게임은 null. */
    private Integer slot;

    @Column(nullable = false)
    private long createdAt;

    @Column(nullable = false)
    private long updatedAt;

    protected GameSession() {}

    public GameSession(String id, long userId, String salt, int schemaVersion, String state) {
        this.id = id;
        this.userId = userId;
        this.salt = salt;
        this.schemaVersion = schemaVersion;
        this.state = state;
        this.createdAt = this.updatedAt = System.currentTimeMillis();
    }

    /**
     * [1] 슬롯 저장 또는 슬롯 불러오기용 세션 복사
     *
     * <p>id 와 slot 만 교체하고 소유자, salt, 스키마 버전, 상태, 턴 번호는 원본 유지.
     *
     * @param newId 복사본 세션 id
     * @param slot 슬롯 번호 (진행 중 게임이면 null)
     */
    public static GameSession copyOf(GameSession source, String newId, Integer slot) {
        GameSession copy = new GameSession(newId, source.userId, source.salt, source.schemaVersion, source.state);
        copy.turnNo = source.turnNo;
        copy.slot = slot;
        return copy;
    }

    public String getId() { return id; }
    public Integer getSlot() { return slot; }
    public long getUserId() { return userId; }
    public String getSalt() { return salt; }
    public int getSchemaVersion() { return schemaVersion; }
    public String getState() { return state; }
    public int getTurnNo() { return turnNo; }
    public long getCreatedAt() { return createdAt; }
    public long getUpdatedAt() { return updatedAt; }

    /**
     * [2] 턴 종료 또는 되감기 후 상태 갱신
     *
     * <p>updatedAt 도 함께 갱신.
     */
    public void update(String newState, int newTurnNo) {
        this.state = newState;
        this.turnNo = newTurnNo;
        this.updatedAt = System.currentTimeMillis();
    }
}
