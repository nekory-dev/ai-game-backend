package dev.abandoned.aigame.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.credit.entity.CreditLedgerEntry;
import dev.abandoned.aigame.credit.entity.LedgerType;
import dev.abandoned.aigame.credit.repository.CreditLedgerRepository;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.support.ApiTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 크레딧 원장 검증: 멱등, 잔액과 원장 일치, 잔액 부족 거절(0 미만 차감 불가), 사용량 차감(음수 허용), 동시 차감과 동시 최초 충전.
 * 사용자 id 는 임의의 큰 값을 쓴다 (credit_* 테이블은 users 와 FK 가 없다).
 */
class CreditServiceTest extends ApiTestBase {

    @Autowired CreditService credits;
    @Autowired CreditLedgerRepository ledger;
    @Autowired JdbcTemplate jdbc;

    private final List<Long> used = new ArrayList<>();

    private long newUserId() {
        long id = ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
        used.add(id);
        return id;
    }

    @AfterEach
    void cleanUp() {
        for (long id : used) {
            jdbc.update("delete from credit_ledger where user_id = ?", id);
            jdbc.update("delete from credit_account where user_id = ?", id);
        }
    }

    private long ledgerRows(long userId) {
        return jdbc.queryForObject("select count(*) from credit_ledger where user_id = ?", Long.class, userId);
    }

    /** [1] 같은 참조로 두 번 충전해도 한 번만 반영 */
    @Test
    void creditIsIdempotent() {
        long u = newUserId();
        assertThat(credits.credit(u, 1000, LedgerType.CHARGE, "order", "o-1", "충전")).isEqualTo(1000);
        assertThat(credits.credit(u, 1000, LedgerType.CHARGE, "order", "o-1", "충전")).isEqualTo(1000);
        assertThat(credits.balance(u)).isEqualTo(1000);
        assertThat(ledgerRows(u)).isEqualTo(1);
    }

    /** [2] 충전 후 차감하면 balance_after 와 최종 잔액이 일치 */
    @Test
    void balanceAfterMatchesRunningBalance() {
        long u = newUserId();
        credits.credit(u, 1000, LedgerType.CHARGE, "order", "o-2", "");
        assertThat(credits.debit(u, 300, LedgerType.USAGE, "usage", "1", "")).isEqualTo(700);

        List<CreditLedgerEntry> rows = credits.history(u, 10);
        assertThat(rows).extracting(CreditLedgerEntry::getBalanceAfter).containsExactly(700L, 1000L);
        assertThat(rows).extracting(CreditLedgerEntry::getDeltaCredits).containsExactly(-300L, 1000L);
        assertThat(ledger.sumByUserId(u)).isEqualTo(credits.balance(u));
    }

    /** [3] 잔액이 모자라는 차감은 402 로 거절하고 잔액과 원장을 바꾸지 않는다 */
    @Test
    void debitBelowZeroIsRejected() {
        long u = newUserId();
        credits.credit(u, 1000, LedgerType.CHARGE, "order", "o-3", "");
        assertThat(credits.debit(u, 1000, LedgerType.REFUND, "refund", "a", "")).isZero();
        long rowsBefore = ledgerRows(u);

        assertThatThrownBy(() -> credits.debit(u, 1, LedgerType.REFUND, "refund", "b", ""))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                    assertThat(e.code()).isEqualTo("CREDIT_REQUIRED");
                });
        assertThat(credits.balance(u)).isZero();
        assertThat(ledgerRows(u)).isEqualTo(rowsBefore);
        assertThat(credits.hasSpendable(u)).isFalse();
    }

    /** [4] 8개 스레드가 동시에 차감해도 잔액이 0 아래로 내려가지 않고 원장 합계와 잔액이 같다 */
    @Test
    void concurrentDebitsNeverGoNegative() throws Exception {
        long u = newUserId();
        credits.credit(u, 1000, LedgerType.CHARGE, "order", "o-4", "");

        List<Callable<Boolean>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String ref = "d-" + i;
            jobs.add(() -> {
                try {
                    credits.debit(u, 300, LedgerType.REFUND, "refund", ref, "");
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            });
        }
        long succeeded = runConcurrently(jobs).stream().filter(Boolean::booleanValue).count();

        // 1000 - 300 x 3 = 100, 4번째부터 거절
        assertThat(succeeded).isEqualTo(3);
        assertThat(credits.balance(u)).isEqualTo(100);
        assertThat(ledger.sumByUserId(u)).isEqualTo(100);
    }

    /** [5] 계정이 없는 사용자의 잔액은 0 */
    @Test
    void unknownUserHasZeroBalance() {
        long u = newUserId();
        assertThat(credits.balance(u)).isZero();
        assertThat(credits.hasSpendable(u)).isFalse();
        assertThat(credits.history(u, 10)).isEmpty();
    }

    /** [6] 금액이 0 이하이면 400 */
    @Test
    void nonPositiveAmountIsRejected() {
        long u = newUserId();
        for (long bad : new long[] {0, -5}) {
            assertThatThrownBy(() -> credits.credit(u, bad, LedgerType.BONUS, "trial", "x", ""))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
            assertThatThrownBy(() -> credits.debit(u, bad, LedgerType.USAGE, "usage", "x", ""))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThat(ledgerRows(u)).isZero();
    }

    /** [7] 계정이 없는 사용자에게 동시에 충전해도 계정 행은 하나이고 합계가 정확 */
    @Test
    void concurrentFirstCreditsCreateOneAccount() throws Exception {
        long u = newUserId();
        List<Callable<Boolean>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String ref = "c-" + i;
            jobs.add(() -> {
                credits.credit(u, 100, LedgerType.CHARGE, "order", ref, "");
                return true;
            });
        }
        runConcurrently(jobs);

        assertThat(jdbc.queryForObject("select count(*) from credit_account where user_id = ?", Long.class, u)).isEqualTo(1);
        assertThat(credits.balance(u)).isEqualTo(800);
        assertThat(ledgerRows(u)).isEqualTo(8);
    }

    /** [8] 같은 참조로 동시에 충전해도 한 번만 반영 */
    @Test
    void concurrentSameRefCreditsApplyOnce() throws Exception {
        long u = newUserId();
        List<Callable<Boolean>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            jobs.add(() -> {
                credits.credit(u, 100, LedgerType.CHARGE, "order", "same", "");
                return true;
            });
        }
        runConcurrently(jobs);

        assertThat(credits.balance(u)).isEqualTo(100);
        assertThat(ledgerRows(u)).isEqualTo(1);
    }

    /** [9] history 의 limit 은 1~100 으로 보정 */
    @Test
    void historyLimitIsClamped() {
        long u = newUserId();
        for (int i = 0; i < 3; i++) credits.credit(u, 10, LedgerType.BONUS, "trial", "h-" + i, "");
        assertThat(credits.history(u, 0)).hasSize(1);
        assertThat(credits.history(u, -3)).hasSize(1);
        assertThat(credits.history(u, 1000)).hasSize(3);
    }

    /** [10] 사용량 차감: 300원 상당(217,391 마이크로 USD)은 3,000 크레딧, 잔액이 음수가 되어도 반영, 같은 usage id 는 한 번만 */
    @Test
    void usageDebitConvertsCostAndAllowsNegative() {
        long u = newUserId();
        credits.credit(u, 100, LedgerType.BONUS, "trial", "u-" + u, "");
        assertThat(credits.debitForUsage(u, 9_000_000_001L, 217_391)).isEqualTo(-2900);
        assertThat(credits.debitForUsage(u, 9_000_000_001L, 217_391)).isEqualTo(-2900);
        assertThat(credits.hasSpendable(u)).isFalse();
        assertThat(ledgerRows(u)).isEqualTo(2);
        jdbc.update("delete from credit_ledger where ref_type = 'usage' and ref_id = '9000000001'");
    }

    /** [11] 비용이 있으면 최소 1 크레딧, 비용이 0 이면 차감 없음 */
    @Test
    void usageDebitMinimumIsOneCredit() {
        long u = newUserId();
        credits.credit(u, 10, LedgerType.BONUS, "trial", "m-" + u, "");
        assertThat(credits.debitForUsage(u, 9_000_000_002L, 1)).isEqualTo(9);
        assertThat(credits.debitForUsage(u, 9_000_000_003L, 0)).isEqualTo(9);
        jdbc.update("delete from credit_ledger where ref_type = 'usage' and ref_id in ('9000000002', '9000000003')");
    }

    /** [12] 원화 환산: 1원 = 10 크레딧 */
    @Test
    void krwToCredits() {
        assertThat(credits.creditsOfKrw(3000)).isEqualTo(30_000);
    }

    /** 모든 작업이 동시에 출발하도록 래치로 맞춰 실행하고 결과를 모은다 (작업 내 예외는 그대로 전파) */
    private <T> List<T> runConcurrently(List<Callable<T>> jobs) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(jobs.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> job : jobs) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return job.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) results.add(f.get());
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
