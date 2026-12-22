package dev.abandoned.aigame.credit.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** 사용자별 크레딧 현재 잔액 (credit_account). 변경은 CreditService 가 행 잠금 안에서만 수행. */

@Entity
@Table(name = "credit_account")
public class CreditAccount {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "balance_credits", nullable = false)
    private long balanceCredits;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    // 1. JPA용 기본 생성자
    protected CreditAccount() {
    }

    // 2. 초기 생성자
    public CreditAccount(Long userId, long balanceCredits, long updatedAt) {
        this.userId = userId;
        this.balanceCredits = balanceCredits;
        this.updatedAt = updatedAt;
        this.version = 0L;
    }

    // 3. Getter
    public Long getUserId() {
        return userId;
    }

    public long getBalanceCredits() {
        return balanceCredits;
    }

    public long getVersion() {
        return version;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    /** [1] 잔액 가감과 갱신 시각 기록 (하한 검사는 서비스에서 수행) */
    public void apply(long deltaCredits, long now) {
        this.balanceCredits += deltaCredits;
        this.updatedAt = now;
    }
}