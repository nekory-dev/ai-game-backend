package dev.abandoned.aigame.legal.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 약관 동의 기록 (terms_agreement): 누가 어느 버전에 언제 동의했는지. 계정을 삭제해도 남는다. */
@Entity
@Table(name = "terms_agreement")
public class TermsAgreement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private long userId;

    @Column(name = "terms_version", nullable = false, length = 32, updatable = false)
    private String termsVersion;

    @Column(name = "agreed_at", nullable = false, updatable = false)
    private long agreedAt;

    protected TermsAgreement() {
    }

    public TermsAgreement(long userId, String termsVersion, long agreedAt) {
        this.userId = userId;
        this.termsVersion = termsVersion;
        this.agreedAt = agreedAt;
    }

    public Long getId() { return id; }
    public long getUserId() { return userId; }
    public String getTermsVersion() { return termsVersion; }
    public long getAgreedAt() { return agreedAt; }
}
