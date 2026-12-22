package dev.abandoned.aigame.credit.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 크레딧 원장 1행 (credit_ledger). 추가만 하고 수정하지 않는다. (type, refType, refId) 는 유일. */

@Entity
@Table(name = "credit_ledger")
public class CreditLedgerEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "delta_credits", nullable = false)
    private long deltaCredits;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private LedgerType type;

    @Column(name = "ref_type", nullable = false, length = 16)
    private String refType;

    @Column(name = "ref_id", nullable = false, length = 64)
    private String refId;

    @Column(name = "balance_after", nullable = false)
    private long balanceAfter;

    @Column(name = "memo", nullable = false, length = 200)
    private String memo;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    // 1. JPA용 기본 생성자
    protected CreditLedgerEntry() {
    }


    // 2. 초기 생성자
    public CreditLedgerEntry(long userId, long deltaCredits, LedgerType type, String refType, String refId, long balanceAfter, String memo, long createdAt) {
        this.userId = userId;
        this.deltaCredits = deltaCredits;
        this.type = type;
        this.refType = refType;
        this.refId = refId;
        this.balanceAfter = balanceAfter;
        this.memo = (memo == null || memo.isBlank()) ? "" : memo;
        this.createdAt = createdAt;
    }

    // 3. Getter
    public Long getId() {
        return id;
    }

    public long getUserId() {
        return userId;
    }

    public long getDeltaCredits() {
        return deltaCredits;
    }

    public LedgerType getType() {
        return type;
    }

    public String getRefType() {
        return refType;
    }

    public String getRefId() {
        return refId;
    }

    public long getBalanceAfter() {
        return balanceAfter;
    }

    public String getMemo() {
        return memo;
    }

    public long getCreatedAt() {
        return createdAt;
    }
}