package dev.abandoned.aigame.credit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.repository.CreditAccountRepository;
import dev.abandoned.aigame.credit.repository.CreditLedgerRepository;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.support.ApiTestBase;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 매달 무료 크레딧 수령 검증. 시각을 2031년 3월 15일(한국 시간)로 고정하고, 가입 시각은 users.created_at 을 직접 바꿔 맞춘다.
 * 기본 설정: 월 3,000 크레딧, 최대 3개월 보관.
 */
class CreditFreeClaimTest extends ApiTestBase {

    static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @Autowired CreditAccountRepository accounts;
    @Autowired CreditLedgerRepository ledger;
    @Autowired UserRepository users;
    @Autowired AppProperties props;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired CreditService realCredits;

    private final List<Long> used = new ArrayList<>();

    private static Clock clockAt(int y, int mo, int d) {
        return Clock.fixed(ZonedDateTime.of(y, mo, d, 12, 0, 0, 0, KST).toInstant(), KST);
    }

    private CreditService serviceAt(Clock clock) {
        return new CreditService(accounts, ledger, users, props, clock);
    }

    private long playerJoinedAt(int y, int mo) throws Exception {
        long id = users.findByEmail(newUser().email()).orElseThrow().getId();
        jdbc.update("update users set created_at = ? where id = ?", ZonedDateTime.of(y, mo, 5, 9, 0, 0, 0, KST).toInstant().toEpochMilli(), id);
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

    /** [1] 이번 달에 가입했으면 이번 달 몫만 수령 가능, 직접 수령해야 들어오고 두 번째 수령은 0 */
    @Test
    void thisMonthOnlyAndClaimOnce() throws Exception {
        long u = playerJoinedAt(2031, 3);
        CreditService svc = serviceAt(clockAt(2031, 3, 15));

        assertThat(tx.execute(s -> svc.freeStatus(u)).months()).containsExactly("2031-03");
        assertThat(svc.balance(u)).isZero();   // 수령 전에는 잔액이 늘지 않는다

        var first = tx.execute(s -> svc.claimFree(u));
        assertThat(first.granted()).isEqualTo(3000);
        assertThat(first.balance()).isEqualTo(3000);

        var second = tx.execute(s -> svc.claimFree(u));
        assertThat(second.granted()).isZero();
        assertThat(second.balance()).isEqualTo(3000);
    }

    /** [2] 오래전 가입자는 최대 보관 개월 수(3)까지만 쌓이고, 다음 달에는 새 달 몫만 추가 */
    @Test
    void accumulatesUpToCapThenNextMonth() throws Exception {
        long u = playerJoinedAt(2030, 1);

        CreditService march = serviceAt(clockAt(2031, 3, 15));
        assertThat(tx.execute(s -> march.freeStatus(u)).months()).containsExactly("2031-01", "2031-02", "2031-03");
        assertThat(tx.execute(s -> march.claimFree(u)).granted()).isEqualTo(9000);

        CreditService april = serviceAt(clockAt(2031, 4, 2));
        var status = tx.execute(s -> april.freeStatus(u));
        assertThat(status.months()).containsExactly("2031-04");
        assertThat(status.credits()).isEqualTo(3000);
        assertThat(tx.execute(s -> april.claimFree(u)).balance()).isEqualTo(12000);
    }

    /** [3] 일부 달만 받아도 나머지는 계속 수령 가능 (달 단위 멱등), 보관 기간이 지난 달은 사라진다 */
    @Test
    void unclaimedMonthsExpirePastCap() throws Exception {
        long u = playerJoinedAt(2030, 1);

        CreditService march = serviceAt(clockAt(2031, 3, 15));
        // 3월 몫만 먼저 받은 상태를 원장으로 재현
        jdbc.update("insert into credit_account (user_id, balance_credits, version, updated_at) values (?, 3000, 0, 0)", u);
        jdbc.update("insert into credit_ledger (user_id, delta_credits, type, ref_type, ref_id, balance_after, memo, created_at) values (?, 3000, 'BONUS', 'free', ?, 3000, '', 0)", u, u + ":2031-03");
        assertThat(tx.execute(s -> march.freeStatus(u)).months()).containsExactly("2031-01", "2031-02");

        // 5월이 되면 보관 범위는 3~5월이라 1, 2월 몫은 사라진다
        CreditService may = serviceAt(clockAt(2031, 5, 3));
        assertThat(tx.execute(s -> may.freeStatus(u)).months()).containsExactly("2031-04", "2031-05");
    }

    /** [4] 같은 계정이 동시에 수령해도 한 번만 지급 */
    @Test
    void concurrentClaimsGrantOnce() throws Exception {
        long u = users.findByEmail(newUser().email()).orElseThrow().getId();
        used.add(u);

        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                Callable<Long> job = () -> {
                    start.await();
                    return realCredits.claimFree(u).granted();
                };
                futures.add(pool.submit(job));
            }
            start.countDown();
            long total = 0;
            for (Future<Long> f : futures) total += f.get();
            assertThat(total).isEqualTo(3000);
            assertThat(realCredits.balance(u)).isEqualTo(3000);
        } finally {
            pool.shutdownNow();
        }
    }
}
