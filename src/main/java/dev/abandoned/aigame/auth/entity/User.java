package dev.abandoned.aigame.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 사용자 계정. */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 공백 제거 및 소문자로 저장. 유일성은 DB 가 대소문자 구분 없이 보장. */
    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    @Column(nullable = false)
    private String role;

    @Column(nullable = false)
    private long createdAt;

    /** 인증 메일의 링크를 열기 전까지 false. 미인증 계정은 로그인 불가. */
    @Column(nullable = false)
    private boolean emailVerified;

    /** 관리자가 비활성화한 계정은 로그인과 API 사용이 모두 막힌다 (데이터는 그대로 보존). */
    @Column(nullable = false)
    private boolean disabled;

    protected User() {}

    public User(String email, String passwordHash, String role) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
        this.createdAt = System.currentTimeMillis();
    }

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getRole() { return role; }
    public long getCreatedAt() { return createdAt; }
    public boolean isEmailVerified() { return emailVerified; }
    public void markEmailVerified() { this.emailVerified = true; }
    public boolean isDisabled() { return disabled; }
    public void setDisabled(boolean disabled) { this.disabled = disabled; }
}
