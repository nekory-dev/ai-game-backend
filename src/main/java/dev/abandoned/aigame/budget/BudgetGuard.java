package dev.abandoned.aigame.budget;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.userkey.KeyRoute;
import dev.abandoned.aigame.userkey.UserKeyService;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 턴 시작 전 비용 한도 검사. 사용자별 일일 한도(한국 시간 0시 초기화)와 서비스 전체 월 한도(매월 1일 0시 초기화)를 본다.
 * role=admin 은 검사와 월 합계에서 모두 제외. 합계는 턴이 끝난 뒤 기록되므로 한 턴이 한도를 약간 넘길 수 있다.
 * 크레딧이 소진된 이용자가 API 키를 등록해 두었다면 서비스 한도 검사 없이 이용자 키 경로로 진행시킨다 (사용자 비용이므로).
 */
@Component
public class BudgetGuard {
    static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final AppProperties.Budget budget;
    private final UsageLogRepository logs;
    private final UserRepository users;
    private final Pricing pricing;
    private final Clock clock;
    private final AppProperties.Credit creditCfg;
    private final CreditService credits;
    private final UserKeyService userKeys;

    @Autowired
    public BudgetGuard(AppProperties props, UsageLogRepository logs, UserRepository users, Pricing pricing, CreditService credits,
                       UserKeyService userKeys) {
        this(props, logs, users, pricing, Clock.system(KST), credits, userKeys);
    }

    /** 테스트에서 시각을 고정하기 위한 생성자 (크레딧 검사 없음). */
    BudgetGuard(AppProperties props, UsageLogRepository logs, UserRepository users, Pricing pricing, Clock clock) {
        this(props, logs, users, pricing, clock, null, null);
    }

    /** 테스트용 생성자 (이용자 키 없음). */
    BudgetGuard(AppProperties props, UsageLogRepository logs, UserRepository users, Pricing pricing, Clock clock, CreditService credits) {
        this(props, logs, users, pricing, clock, credits, null);
    }

    BudgetGuard(AppProperties props, UsageLogRepository logs, UserRepository users, Pricing pricing, Clock clock, CreditService credits,
                UserKeyService userKeys) {
        this.creditCfg = props.getCredit();
        this.credits = credits;
        this.userKeys = userKeys;
        this.budget = props.getBudget();
        this.logs = logs;
        this.users = users;
        this.pricing = pricing;
        this.clock = clock;
    }

    /**
     * [1] 비용 한도 검사
     *
     * 크레딧이 소진되고 이용자 키가 등록돼 있으면 USER 경로로 진행시킨다 (월 전체 한도 검사 없음). 그 외에는 월 전체 한도를 먼저 보고,
     * 다음에 사용자 한도를 본다. 크레딧(app.credit.enabled)를 쓰면 일일 한도 대신 크레딧 잔액이 0 보다 커야 한다.
     *
     * @return 이번 호출 묶음에 쓸 키 경로 (SERVER: 서비스 키, USER: 이용자 키)
     * @throws ApiException 월 전체 한도 도달 시 503 (SERVICE_BUDGET_EXCEEDED), 일일 한도 도달 시 429 (DAILY_BUDGET_EXCEEDED),
     *                      크레딧 부족 시 402 (CREDIT_REQUIRED, 이용자 키 기능이 켜져 있으면 OWN_KEY_REQUIRED)
     */
    public KeyRoute check(long userId) {
        if (!budget.isEnabled() || isAdmin(userId)) return KeyRoute.SERVER;   // 관리자는 한도와 크레딧 잔액으로 막지 않는다 (크레딧은 차감되어 잔액이 음수가 될 수 있다). 비용은 월 합계에서 제외되므로 서비스 한도에 영향이 없다
        if (ownKeyApplies(userId)) return KeyRoute.USER;
        if (logs.sumOfPlayers(startOfMonth()) >= pricing.krwToMicroUsd(budget.getMonthlyTotalKrw())) {
            throw ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "error.service_budget", "SERVICE_BUDGET_EXCEEDED");
        }
        if (creditCfg.isEnabled() && credits != null) {
            if (!credits.hasSpendable(userId)) {
                if (userKeys != null && userKeys.enabled()) throw UserKeyService.required();   // 이용자 키 등록 안내 (게임은 진행 불가)
                throw ApiException.of(HttpStatus.PAYMENT_REQUIRED, "error.credit_short", "CREDIT_REQUIRED");
            }
            return KeyRoute.SERVER;
        }
        if (logs.sumOfUser(userId, startOfDay()) >= pricing.krwToMicroUsd(budget.getDailyUserKrw())) {
            throw ApiException.of(HttpStatus.TOO_MANY_REQUESTS, "error.daily_limit", "DAILY_BUDGET_EXCEEDED");
        }
        return KeyRoute.SERVER;
    }

    /**
     * [1-1] 한도 검사 없이 키 경로만 판정 (같은 턴의 연속 호출용)
     *
     * 이미 시작된 턴의 상태 패스처럼 새로 거절하면 안 되는 호출에 쓴다. 크레딧이 소진되고 이용자 키가 있으면 USER, 아니면 SERVER.
     */
    public KeyRoute peek(long userId) {
        if (!budget.isEnabled() || isAdmin(userId)) return KeyRoute.SERVER;
        return ownKeyApplies(userId) ? KeyRoute.USER : KeyRoute.SERVER;
    }

    /** [1-2] 크레딧이 소진됐고 이용자 키가 등록돼 있어 이용자 키로 진행해야 하는지 */
    private boolean ownKeyApplies(long userId) {
        return userKeys != null && userKeys.enabled() && creditCfg.isEnabled() && credits != null
                && !credits.hasSpendable(userId) && userKeys.has(userId);
    }

    /** [2] role=admin 여부 (대소문자 무시, 없는 사용자는 일반 사용자로 취급) */
    private boolean isAdmin(long userId) {
        return users.findById(userId).map(u -> "admin".equalsIgnoreCase(u.getRole())).orElse(false);
    }

    /** [3] 한국 시간 오늘 0시 (epoch ms) */
    public long startOfDay() {
        return ZonedDateTime.ofInstant(clock.instant(), KST).toLocalDate().atStartOfDay(KST).toInstant().toEpochMilli();
    }

    /** [4] 한국 시간 이번 달 1일 0시 (epoch ms) */
    public long startOfMonth() {
        return ZonedDateTime.ofInstant(clock.instant(), KST).toLocalDate().withDayOfMonth(1).atStartOfDay(KST).toInstant().toEpochMilli();
    }
}
