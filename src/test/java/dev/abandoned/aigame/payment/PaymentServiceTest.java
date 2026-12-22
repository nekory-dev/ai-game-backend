package dev.abandoned.aigame.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.payment.dto.PaymentDtos.OrderView;
import dev.abandoned.aigame.payment.dto.PaymentDtos.PaymentResult;
import dev.abandoned.aigame.payment.gateway.PaymentGateway;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

/** 주문, 승인, 환불, 대사 검증 (가짜 결제사). 기본 상품은 10 크레딧(1원)만 열려 있다. */
class PaymentServiceTest extends PaymentTestSupport {

    @Autowired PaymentGateway gateway;

    private static String key() { return "fake_" + UUID.randomUUID(); }

    private static void assertApi(Runnable r, HttpStatus status, String code) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(status);
            if (code != null) assertThat(e.code()).isEqualTo(code);
        });
    }

    /** [1] 열린 상품은 서버가 정한 금액과 크레딧(1원 = 10 크레딧)로 주문되고, 막아둔 상품과 없는 상품은 거절 */
    @Test
    void orderUsesServerSidePriceAndRefusesDisabledProducts() {
        long u = newUserId();
        OrderView order = payments.createOrder(u, "charge-1");
        assertThat(order.amountKrw()).isEqualTo(1);
        assertThat(order.grantedCredits()).isEqualTo(10);
        assertThat(order.status()).isEqualTo("CREATED");

        assertApi(() -> payments.createOrder(u, "charge-100000"), HttpStatus.FORBIDDEN, "PRODUCT_DISABLED");
        assertApi(() -> payments.createOrder(u, "nope"), HttpStatus.BAD_REQUEST, null);
        assertThat(payments.config().products()).extracting(p -> p.credits()).containsExactly(10L, 100L, 1_000L, 10_000L, 100_000L, 1_000_000L);
        assertThat(payments.config().products()).filteredOn(p -> p.enabled()).hasSize(1);
    }

    /** [2] 승인하면 크레딧이 지급되고, 같은 승인을 다시 보내도 한 번만 지급 (다른 결제 키는 409) */
    @Test
    void confirmCreditsOnceAndIsIdempotent() {
        long u = newUserId();
        OrderView order = payments.createOrder(u, "charge-1");
        String key = key();

        PaymentResult first = payments.confirm(u, key, order.orderId(), 1);
        assertThat(first.status()).isEqualTo("APPROVED");
        assertThat(first.balance()).isEqualTo(10);

        PaymentResult again = payments.confirm(u, key, order.orderId(), 1);
        assertThat(again.balance()).isEqualTo(10);
        assertThat(credits.balance(u)).isEqualTo(10);
        assertThat(ledgerRows(u)).isEqualTo(1);

        assertApi(() -> payments.confirm(u, key(), order.orderId(), 1), HttpStatus.CONFLICT, "ORDER_CLOSED");
    }

    /** [3] 브라우저가 보낸 금액이 주문과 다르면 400 이고 지급 없이 주문은 그대로 */
    @Test
    void amountMismatchIsRefused() {
        long u = newUserId();
        OrderView order = payments.createOrder(u, "charge-1");
        assertApi(() -> payments.confirm(u, key(), order.orderId(), 100_000), HttpStatus.BAD_REQUEST, "AMOUNT_MISMATCH");
        assertThat(credits.balance(u)).isZero();
        assertThat(statusOf(order.orderId())).isEqualTo("CREATED");
    }

    /** [4] 남의 주문은 승인할 수 없다 (404) */
    @Test
    void anotherUsersOrderIsNotFound() {
        long owner = newUserId();
        long other = newUserId();
        OrderView order = payments.createOrder(owner, "charge-1");
        assertApi(() -> payments.confirm(other, key(), order.orderId(), 1), HttpStatus.NOT_FOUND, null);
        assertThat(credits.balance(owner)).isZero();
        assertThat(credits.balance(other)).isZero();
    }

    /** [5] 결제사가 거절하면 402 PAYMENT_FAILED, 주문은 FAILED 이고 지급 없음, 이후 같은 주문은 닫힘 */
    @Test
    void gatewayRejectionFailsTheOrder() {
        long u = newUserId();
        OrderView order = payments.createOrder(u, "charge-1");
        assertApi(() -> payments.confirm(u, "fake_fail_" + UUID.randomUUID(), order.orderId(), 1), HttpStatus.PAYMENT_REQUIRED, "PAYMENT_FAILED");
        assertThat(statusOf(order.orderId())).isEqualTo("FAILED");
        assertThat(credits.balance(u)).isZero();
        assertApi(() -> payments.confirm(u, key(), order.orderId(), 1), HttpStatus.CONFLICT, "ORDER_CLOSED");
    }

    /** [6] 같은 승인을 동시에 여러 번 보내도 한 번만 지급 */
    @Test
    void concurrentConfirmsCreditOnce() throws Exception {
        long u = newUserId();
        OrderView order = payments.createOrder(u, "charge-1");
        String key = key();

        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                Callable<Long> job = () -> {
                    start.await();
                    return payments.confirm(u, key, order.orderId(), 1).balance();
                };
                futures.add(pool.submit(job));
            }
            start.countDown();
            for (Future<Long> f : futures) assertThat(f.get()).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }
        assertThat(credits.balance(u)).isEqualTo(10);
        assertThat(ledgerRows(u)).isEqualTo(1);
    }

    /** [7] 환불하면 크레딧이 회수되고 주문이 REFUNDED, 환불 가능 금액을 넘으면 400 */
    @Test
    void refundClawsBackCreditsAndClosesTheOrder() {
        long u = newUserId();
        OrderView order = buyMinimum(u);

        assertApi(() -> payments.refund(1, order.orderId(), 2, "과다"), HttpStatus.BAD_REQUEST, "REFUND_AMOUNT");
        var refund = payments.refund(1, order.orderId(), 1, "테스트 환불");
        assertThat(refund.status()).isEqualTo("DONE");
        assertThat(refund.creditsClawed()).isEqualTo(10);
        assertThat(credits.balance(u)).isZero();
        assertThat(statusOf(order.orderId())).isEqualTo("REFUNDED");
        assertApi(() -> payments.refund(1, order.orderId(), 1, "또"), HttpStatus.BAD_REQUEST, "REFUND_AMOUNT");
    }

    /** [8] 이미 크레딧을 쓴 주문은 환불할 수 없고 주문과 잔액은 그대로 */
    @Test
    void spentCreditsBlockTheRefund() {
        long u = newUserId();
        OrderView order = buyMinimum(u);
        credits.debitForUsage(u, 9_100_000_001L, 217_391);   // 3,000 크레딧 사용 -> 잔액 음수
        long balance = credits.balance(u);

        assertApi(() -> payments.refund(1, order.orderId(), 1, "사용 후"), HttpStatus.CONFLICT, "ALREADY_SPENT");
        assertThat(credits.balance(u)).isEqualTo(balance);
        assertThat(statusOf(order.orderId())).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("select status from payment_refund where order_id = ?", String.class, order.orderId())).isEqualTo("FAILED");
    }

    /** [9] 승인되지 않은 주문은 환불할 수 없다 */
    @Test
    void unapprovedOrdersCannotBeRefunded() {
        long u = newUserId();
        OrderView order = payments.createOrder(u, "charge-1");
        assertApi(() -> payments.refund(1, order.orderId(), 1, ""), HttpStatus.CONFLICT, "NOT_REFUNDABLE");
    }

    /** [10] 대사: 오래된 미결제 주문은 만료, 결제사에서는 승인됐는데 지급이 끊긴 주문(결제 키 기록됨)은 복구 */
    @Test
    void reconcileExpiresStaleOrdersAndRecoversInterruptedApprovals() {
        long u = newUserId();
        OrderView plain = payments.createOrder(u, "charge-1");
        OrderView interrupted = payments.createOrder(u, "charge-1");
        String key = key();
        gateway.confirm(key, interrupted.orderId(), 1);   // 결제사에서는 승인된 상태
        jdbc.update("update payment_order set payment_key = ? where order_id = ?", key, interrupted.orderId());
        jdbc.update("update payment_order set created_at = created_at - 3600000 where user_id = ?", u);

        assertThat(payments.reconcileStaleOrders()).isEqualTo(2);

        assertThat(statusOf(plain.orderId())).isEqualTo("EXPIRED");
        assertThat(statusOf(interrupted.orderId())).isEqualTo("APPROVED");
        assertThat(credits.balance(u)).isEqualTo(10);
    }

    /** [11] 같은 결제 키를 다른 주문에 쓰면 거절 */
    @Test
    void paymentKeyCannotBeReusedAcrossOrders() {
        long u = newUserId();
        OrderView a = payments.createOrder(u, "charge-1");
        OrderView b = payments.createOrder(u, "charge-1");
        String key = key();
        payments.confirm(u, key, a.orderId(), 1);
        assertApi(() -> payments.confirm(u, key, b.orderId(), 1), HttpStatus.CONFLICT, "ORDER_CLOSED");
        assertThat(credits.balance(u)).isEqualTo(10);
    }
}
