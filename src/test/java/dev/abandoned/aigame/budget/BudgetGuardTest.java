package dev.abandoned.aigame.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.support.ApiTestBase;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 한도 판정의 경계 검증. 시각을 2031년 3월 15일 낮 12시(한국 시간)로 고정하고 그 달의 기록만 넣어, 다른 테스트의 기록과 섞이지 않게 한다.
 * 한도는 기본값: 하루 300원(217,391 마이크로 USD), 월 50,000원(36,231,884 마이크로 USD).
 */
class BudgetGuardTest extends ApiTestBase {

    @Autowired UsageLogRepository logs;
    @Autowired UserRepository users;
    @Autowired Pricing pricing;
    @Autowired AppProperties props;
    @Autowired JdbcTemplate jdbc;

    private static final long DAILY = 217_391;
    private static final long MONTHLY = 36_231_884;

    private final Clock now = Clock.fixed(at(2031, 3, 15, 12, 0, 0, 0), BudgetGuard.KST);
    private final List<UsageLog> created = new ArrayList<>();

    private static java.time.Instant at(int y, int mo, int d, int h, int mi, int s, int ms) {
        return ZonedDateTime.of(y, mo, d, h, mi, s, ms * 1_000_000, BudgetGuard.KST).toInstant();
    }

    private BudgetGuard guard() { return new BudgetGuard(props, logs, users, pricing, now); }

    private long newPlayer() throws Exception { return users.findByEmail(newUser().email()).orElseThrow().getId(); }

    private long newAdmin() throws Exception {
        long id = newPlayer();
        jdbc.update("update users set role = 'admin' where id = ?", id);
        return id;
    }

    private void spend(long userId, long microUsd, java.time.Instant when) {
        created.add(logs.save(new UsageLog(userId, "s-" + userId, 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), microUsd, when.toEpochMilli())));
    }

    @AfterEach
    void cleanUp() { logs.deleteAll(created); }

    /** [1] 일일 한도 직전은 통과하고 한도에 닿으면 429 + DAILY_BUDGET_EXCEEDED */
    @Test
    void theDailyLimitBlocksAtTheLimitAndNotBefore() throws Exception {
        long u = newPlayer();
        spend(u, DAILY - 1, at(2031, 3, 15, 9, 0, 0, 0));
        assertThatCode(() -> guard().check(u)).doesNotThrowAnyException();
        spend(u, 1, at(2031, 3, 15, 9, 5, 0, 0));
        assertThatThrownBy(() -> guard().check(u)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(e.code()).isEqualTo("DAILY_BUDGET_EXCEEDED");
            assertThat(e.getMessage()).isEqualTo("오늘 사용 가능한 AI 대화 한도에 도달했습니다. 내일 0시에 초기화됩니다.");
        });
    }

    /** [2] 다른 사용자의 사용량은 내 일일 한도에 영향 없음 */
    @Test
    void anotherPlayersSpendingDoesNotCountAgainstMe() throws Exception {
        long heavy = newPlayer();
        long light = newPlayer();
        spend(heavy, DAILY * 3, at(2031, 3, 15, 9, 0, 0, 0));
        assertThatCode(() -> guard().check(light)).doesNotThrowAnyException();
    }

    /** [3] 한국 시간 자정 경계: 전날 23:59:59.999 는 제외, 당일 00:00:00.000 은 포함 */
    @Test
    void theDayStartsAtMidnightInSeoul() throws Exception {
        long u = newPlayer();
        spend(u, DAILY * 2, at(2031, 3, 14, 23, 59, 59, 999));
        assertThatCode(() -> guard().check(u)).as("yesterday's spending is not counted").doesNotThrowAnyException();
        spend(u, DAILY, at(2031, 3, 15, 0, 0, 0, 0));
        assertThatThrownBy(() -> guard().check(u)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("DAILY_BUDGET_EXCEEDED"));
    }

    /** [4] 월 전체 한도 도달 시 모든 일반 사용자에게 503 + SERVICE_BUDGET_EXCEEDED (일일 한도보다 먼저 판정) */
    @Test
    void theMonthlyTotalStopsEveryPlayer() throws Exception {
        long spender = newPlayer();
        long other = newPlayer();
        spend(spender, MONTHLY - 1, at(2031, 3, 2, 10, 0, 0, 0));
        assertThatCode(() -> guard().check(other)).doesNotThrowAnyException();
        spend(spender, 1, at(2031, 3, 3, 10, 0, 0, 0));
        assertThatThrownBy(() -> guard().check(other)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.code()).isEqualTo("SERVICE_BUDGET_EXCEEDED");
            assertThat(e.getMessage()).isEqualTo("아직 개발중인 프로그램입니다. 런칭도 기대해주세요.");
        });
    }

    /** [5] 월 경계: 전월 말 기록은 제외, 매월 1일 0시 기록은 포함 */
    @Test
    void theMonthStartsOnTheFirstAtMidnightInSeoul() throws Exception {
        long spender = newPlayer();
        long other = newPlayer();
        spend(spender, MONTHLY * 2, at(2031, 2, 28, 23, 59, 59, 999));
        assertThatCode(() -> guard().check(other)).as("last month is not counted").doesNotThrowAnyException();
        spend(spender, MONTHLY, at(2031, 3, 1, 0, 0, 0, 0));
        assertThatThrownBy(() -> guard().check(other)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SERVICE_BUDGET_EXCEEDED"));
    }

    /** [6] 관리자는 일일 한도와 월 한도 모두 무시 */
    @Test
    void anAdminIsNeverBlocked() throws Exception {
        long admin = newAdmin();
        long other = newPlayer();
        spend(other, MONTHLY * 2, at(2031, 3, 2, 10, 0, 0, 0));      // 월 한도 초과 상태
        spend(admin, DAILY * 10, at(2031, 3, 15, 9, 0, 0, 0));       // 관리자 본인의 일일 초과
        assertThatCode(() -> guard().check(admin)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard().check(other)).isInstanceOf(ApiException.class);   // 일반 사용자는 막힘
    }

    /** [7] 관리자 사용분은 월 합계에 포함하지 않아 일반 사용자를 막지 않음 */
    @Test
    void anAdminsSpendingIsLeftOutOfTheMonthlyTotal() throws Exception {
        long admin = newAdmin();
        long player = newPlayer();
        spend(admin, MONTHLY * 5, at(2031, 3, 2, 10, 0, 0, 0));
        assertThatCode(() -> guard().check(player)).doesNotThrowAnyException();
    }

    /** [8] 한도 기능을 끄면 검사하지 않음 */
    @Test
    void switchingTheBudgetOffSkipsTheChecks() throws Exception {
        long u = newPlayer();
        spend(u, DAILY * 5, at(2031, 3, 15, 9, 0, 0, 0));
        props.getBudget().setEnabled(false);
        try {
            assertThatCode(() -> guard().check(u)).doesNotThrowAnyException();
        } finally {
            props.getBudget().setEnabled(true);
        }
    }
}
