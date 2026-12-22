package dev.abandoned.aigame.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 로그인 세션. 기본키는 쿠키 토큰의 SHA-256 해시 (토큰 원문은 저장하지 않음). */
@Entity
@Table(name = "user_session")
public class UserSession {

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private long lastSeenAt;

    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    @Column(name = "user_agent", length = 200)
    private String userAgent;

    protected UserSession() {}

    public UserSession(String tokenHash, long userId, long now, long expiresAt, String userAgent) {
        this.tokenHash = tokenHash;
        this.userId = userId;
        this.createdAt = now;
        this.lastSeenAt = now;
        this.expiresAt = expiresAt;
        this.userAgent = userAgent;
    }

    public String getTokenHash() { return tokenHash; }
    public long getUserId() { return userId; }
    public long getCreatedAt() { return createdAt; }
    public long getLastSeenAt() { return lastSeenAt; }
    public long getExpiresAt() { return expiresAt; }
    public String getUserAgent() { return userAgent; }
}
