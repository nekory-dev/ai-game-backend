package dev.abandoned.aigame.budget;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 모델 호출 1회(패스)의 토큰 사용량과 추정 비용 (usage_log). 한도 판정과 관리자 사용량 조회의 원본. */
@Entity
@Table(name = "usage_log")
public class UsageLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    /** 1 = 서사 패스, 2 = 상태 패스 */
    @Column(name = "pass_no", nullable = false)
    private int passNo;

    @Column(nullable = false, length = 64)
    private String model;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "cached_tokens", nullable = false)
    private int cachedTokens;

    @Column(name = "output_tokens", nullable = false)
    private int outputTokens;

    @Column(name = "thought_tokens", nullable = false)
    private int thoughtTokens;

    /** 단가표로 환산한 추정 비용 (1 = 0.000001 USD) */
    @Column(name = "cost_micro_usd", nullable = false)
    private long costMicroUsd;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    /** 호출에 쓴 키의 출처: SERVER(서비스 키) 또는 USER(이용자 키). USER 는 서비스 한도 합계와 크레딧 차감에서 제외. */
    @Column(name = "key_source", nullable = false, length = 8)
    private String keySource = "SERVER";

    protected UsageLog() {}

    public UsageLog(long userId, String sessionId, int passNo, String model, Pricing.Tokens tokens, long costMicroUsd, long createdAt) {
        this(userId, sessionId, passNo, model, tokens, costMicroUsd, createdAt, "SERVER");
    }

    public UsageLog(long userId, String sessionId, int passNo, String model, Pricing.Tokens tokens, long costMicroUsd, long createdAt,
                    String keySource) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.passNo = passNo;
        this.model = model;
        this.promptTokens = tokens.prompt();
        this.cachedTokens = tokens.cached();
        this.outputTokens = tokens.output();
        this.thoughtTokens = tokens.thought();
        this.costMicroUsd = costMicroUsd;
        this.createdAt = createdAt;
        this.keySource = keySource;
    }

    public Long getId() { return id; }
    public long getUserId() { return userId; }
    public String getSessionId() { return sessionId; }
    public int getPassNo() { return passNo; }
    public String getModel() { return model; }
    public int getPromptTokens() { return promptTokens; }
    public int getCachedTokens() { return cachedTokens; }
    public int getOutputTokens() { return outputTokens; }
    public int getThoughtTokens() { return thoughtTokens; }
    public long getCostMicroUsd() { return costMicroUsd; }
    public long getCreatedAt() { return createdAt; }
    public String getKeySource() { return keySource; }
}
