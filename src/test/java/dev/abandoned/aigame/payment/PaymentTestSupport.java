package dev.abandoned.aigame.payment;

import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.payment.dto.PaymentDtos.OrderView;
import dev.abandoned.aigame.payment.service.PaymentService;
import dev.abandoned.aigame.support.ApiTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * 결제와 크레딧 테스트 공용 베이스: 결제와 크레딧을 켠 컨텍스트, 가짜 결제사의 전체 상한(횟수, 금액)이 테스트끼리 섞이지 않도록
 * 매 테스트 전후로 결제 테이블을 비우고, 사용한 사용자 id 의 크레딧 기록을 지운다. 결제와 크레딧 테이블은 users 와 FK 가 없어 임의의 큰 id 를 쓴다.
 */
@TestPropertySource(properties = {"app.payment.enabled=true", "app.credit.enabled=true", "app.payment.secret-key=TOP-SECRET-DO-NOT-LEAK"})
abstract class PaymentTestSupport extends ApiTestBase {

    @Autowired protected PaymentService payments;
    @Autowired protected CreditService credits;
    @Autowired protected JdbcTemplate jdbc;

    protected final List<Long> used = new ArrayList<>();

    protected long newUserId() {
        long id = ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
        used.add(id);
        return id;
    }

    protected void track(long userId) { used.add(userId); }

    @BeforeEach
    @AfterEach
    void cleanPayments() {
        jdbc.update("delete from payment_refund");
        jdbc.update("delete from payment_order");
        for (long id : used) {
            jdbc.update("delete from credit_ledger where user_id = ?", id);
            jdbc.update("delete from credit_account where user_id = ?", id);
        }
    }

    /** 최소 상품(1원 = 10 크레딧)을 주문하고 가짜 결제 키로 승인까지 마친다. */
    protected OrderView buyMinimum(long userId) {
        OrderView order = payments.createOrder(userId, "charge-1");
        payments.confirm(userId, "fake_" + UUID.randomUUID(), order.orderId(), order.amountKrw());
        return order;
    }

    protected long ledgerRows(long userId) {
        return jdbc.queryForObject("select count(*) from credit_ledger where user_id = ?", Long.class, userId);
    }

    protected String statusOf(String orderId) {
        return jdbc.queryForObject("select status from payment_order where order_id = ?", String.class, orderId);
    }
}
