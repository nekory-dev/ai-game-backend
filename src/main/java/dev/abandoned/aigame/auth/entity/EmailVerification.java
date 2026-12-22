package dev.abandoned.aigame.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 이메일 인증 대기 항목. 토큰 원문은 저장하지 않고 SHA-256 (hex) 해시만 보관. */
@Entity
@Table(name = "email_verifications")
public class EmailVerification {

    @Id
    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private long expiresAt;

    @Column(nullable = false)
    private long createdAt;

    protected EmailVerification() {}

    public EmailVerification(String tokenHash, Long userId, long expiresAt, long createdAt) {
        this.tokenHash = tokenHash;
        this.userId = userId;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public String getTokenHash() { return tokenHash; }
    public Long getUserId() { return userId; }
    public long getExpiresAt() { return expiresAt; }
    public long getCreatedAt() { return createdAt; }
}
