package dev.abandoned.aigame.game.session.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** 채팅 메시지 엔티티 (game_message). 실제 본문, 사고 과정, 상태 스냅샷 보관. */
@Entity
@Table(name = "game_message")
public class GameMessage {

    @EmbeddedId
    private GameMessageId id;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(nullable = false, columnDefinition = "longtext")
    private String content;

    @Column(columnDefinition = "longtext")
    private String thinking;

    @Column(columnDefinition = "longtext")
    private String statusThinking;

    @Column(columnDefinition = "longtext")
    private String status;

    @Column(name = "usage_info", columnDefinition = "text")
    private String usageInfo;

    /** 해당 턴 종료 시점의 해금 상태 (GateState#snapshot 참조). 보관 이전에 저장된 행은 null. */
    @Column(name = "gate_json", columnDefinition = "text")
    private String gateJson;

    @Column(nullable = false)
    private boolean isError;

    @Column(nullable = false)
    private long createdAt;

    protected GameMessage() {}

    public GameMessage(String sessionId, int seq, String role, String content) {
        this.id = new GameMessageId(sessionId, seq);
        this.role = role;
        this.content = content;
        this.createdAt = System.currentTimeMillis();
    }

    public GameMessageId getId() { return id; }
    public int getSeq() { return id.getSeq(); }
    public String getRole() { return role; }
    public String getContent() { return content; }
    public String getThinking() { return thinking; }
    public String getStatusThinking() { return statusThinking; }
    public String getStatus() { return status; }
    public String getUsageInfo() { return usageInfo; }
    public String getGateJson() { return gateJson; }
    public boolean isError() { return isError; }
    public long getCreatedAt() { return createdAt; }

    public GameMessage thinking(String v) { this.thinking = v; return this; }
    public GameMessage statusThinking(String v) { this.statusThinking = v; return this; }
    public GameMessage status(String v) { this.status = v; return this; }
    public GameMessage usageInfo(String v) { this.usageInfo = v; return this; }
    public GameMessage gate(String v) { this.gateJson = v; return this; }
    public GameMessage error(boolean v) { this.isError = v; return this; }
    public GameMessage content(String v) { this.content = v; return this; }
    public GameMessage createdAt(long v) { this.createdAt = v; return this; }
}
