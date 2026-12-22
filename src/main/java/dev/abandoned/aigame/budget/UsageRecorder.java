package dev.abandoned.aigame.budget;

import dev.abandoned.aigame.userkey.CallerKey;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.gemini.service.GeminiService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 모델 호출이 끝난 즉시 usage_log 에 비용을 기록하고, 크레딧을 쓰는 설정이면 관리자를 포함한 모든 계정의 크레딧에서 같은 비용을 차감 (관리자는 잔액이 음수가 되어도 막지 않는다, BudgetGuard). 기록 실패가 플레이어의 턴을 막아서는 안 되므로 예외는 로그만 남긴다. */
@Component
public class UsageRecorder {
    private static final Logger log = LoggerFactory.getLogger(UsageRecorder.class);

    /** usage_log.pass_no 값: 서사, 상태, 압축 요약, 압축 병합, 임베딩 */
    public static final int PASS_NARRATIVE = 1;
    public static final int PASS_STATUS = 2;
    public static final int PASS_COMPRESS = 3;
    public static final int PASS_MERGE = 4;
    public static final int PASS_EMBEDDING = 5;

    private final UsageLogRepository logs;
    private final Pricing pricing;
    private final CreditService credits;
    private final AppProperties.Credit creditCfg;
    private final AppProperties.Budget budgetCfg;

    public UsageRecorder(UsageLogRepository logs, Pricing pricing, CreditService credits, AppProperties props) {
        this.logs = logs;
        this.pricing = pricing;
        this.credits = credits;
        this.creditCfg = props.getCredit();
        this.budgetCfg = props.getBudget();
    }

    /**
     * [2] 모델 호출 1회의 추정 비용 계산 (기록하지 않음, 개발자 모니터 표시용)
     *
     * @return 마이크로 USD (사용량이 없으면 0)
     */
    public long costMicroUsd(String model, JsonNode usage) {
        Pricing.Tokens tokens = Pricing.tokensOf(usage);
        return tokens.isEmpty() ? 0 : pricing.costMicroUsd(model, tokens);
    }

    /** [2-1] 캐시 적중으로 아낀 비용 (마이크로 USD, 개발자 모니터 표시용) */
    public long cacheSavedMicroUsd(String model, JsonNode usage) {
        return pricing.cacheSavedMicroUsd(model, Pricing.tokensOf(usage));
    }

    /** [3] 마이크로 USD 를 원화(소수점 첫째 자리)로 환산 */
    public double toKrwTenths(long microUsd) {
        return pricing.microUsdToKrwTenths(microUsd);
    }

    /**
     * [1] 모델 호출 1회의 사용량 기록
     *
     * 호출 직후 기록하므로 뒤 단계가 실패해도 이미 나간 비용은 남는다. 사용량이 없거나 모두 0이면 기록하지 않는다.
     *
     * @param passNo PASS_* 상수 (1 = 서사, 2 = 상태, 3 = 압축 요약, 4 = 압축 병합, 5 = 임베딩)
     * @param model 호출한 모델 이름 (단가 조회 키)
     * @param usage 모델 응답의 usage 객체 (객체가 아니면 무시)
     */
    public void record(long userId, String sessionId, int passNo, String model, JsonNode usage) {
        save(userId, sessionId, passNo, model, Pricing.tokensOf(usage));
    }

    /**
     * [4] 임베딩 호출 1회의 사용량 기록
     *
     * 임베딩 API 는 토큰 수를 주지 않으므로 입력 글자 수로 추정한 토큰으로 계산한다. 호출이 성공한 뒤에만 부를 것.
     */
    public void recordEmbedding(long userId, String sessionId, String text) {
        save(userId, sessionId, PASS_EMBEDDING, GeminiService.EMBEDDING_MODEL, new Pricing.Tokens(embeddingTokens(text), 0, 0, 0));
    }

    /**
     * [5] 임베딩 입력 텍스트의 추정 토큰 수 (글자 수 / app.budget.embedding-chars-per-token, 올림)
     */
    public int embeddingTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return (int) Math.ceil(text.length() / budgetCfg.getEmbeddingCharsPerToken());
    }

    /**
     * [6] 임베딩 토큰 수의 추정 비용 (마이크로 USD, 기록하지 않음, 개발자 모니터 표시용)
     */
    public long embeddingCostMicroUsd(int tokens) {
        return tokens <= 0 ? 0 : pricing.costMicroUsd(GeminiService.EMBEDDING_MODEL, new Pricing.Tokens(tokens, 0, 0, 0));
    }

    private static final ThreadLocal<Boolean> FREE = ThreadLocal.withInitial(() -> false);

    /** 현재 스레드가 무료 실행 중인가 (백그라운드 작업이 새 스레드로 넘어갈 때 문맥을 잇는 데 사용) */
    public static boolean isFree() { return FREE.get(); }

    /**
     * [8] 실행 중인 모델 호출 비용을 크레딧에서 차감하지 않고 기록만 한다 (백그라운드 작업은 {@link dev.abandoned.aigame.game.session.support.BackgroundWork} 가 문맥을 잇는다)
     */
    public static <T> T withoutCharge(java.util.function.Supplier<T> action) {
        FREE.set(true);
        try {
            return action.get();
        } finally {
            FREE.remove();
        }
    }

    /** [7] 토큰 수로 비용을 계산해 usage_log 에 저장하고 크레딧 차감 (실패는 로그만) */
    private void save(long userId, String sessionId, int passNo, String model, Pricing.Tokens tokens) {
        try {
            if (tokens.isEmpty()) return;
            long cost = pricing.costMicroUsd(model, tokens);
            boolean ownKey = CallerKey.isUser();   // 이용자 키 호출은 기록만 하고 크레딧을 차감하지 않는다 (사용자 비용)
            UsageLog saved = logs.save(new UsageLog(userId, sessionId, passNo, model, tokens, cost, System.currentTimeMillis(), ownKey ? "USER" : "SERVER"));
            if (creditCfg.isEnabled() && !ownKey && !FREE.get()) credits.debitForUsage(userId, saved.getId(), cost);
        } catch (RuntimeException e) {
            log.warn("usage 기록 실패 (userId={}, pass={})", userId, passNo, e);
        }
    }
}
