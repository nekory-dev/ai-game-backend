package dev.abandoned.aigame.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

/** 가짜 결제사의 전체 결제 횟수 상한 (여기서는 2회, 금액 상한은 넉넉히). 시험 결제 비용의 상한이므로 환불해도 횟수는 돌아오지 않는다. */
@TestPropertySource(properties = {"app.payment.fake-max-payments=2", "app.payment.fake-max-total-krw=100"})
class PaymentCountLimitTest extends PaymentTestSupport {

    /** [1] 상한 횟수까지만 승인되고 그 뒤에는 주문도 거절 (사용자가 달라도 합산) */
    @Test
    void theGlobalPaymentCountIsCapped() {
        buyMinimum(newUserId());
        assertThat(payments.config().limitReached()).isFalse();
        buyMinimum(newUserId());

        assertThat(payments.config().limitReached()).isTrue();
        assertThatThrownBy(() -> payments.createOrder(newUserId(), "charge-1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("PAYMENT_LIMIT_REACHED");
                });
    }

    /** [2] 상한 직전에 만들어 둔 주문도 승인 시점에 상한을 다시 확인 */
    @Test
    void ordersCreatedBeforeTheCapAreRecheckedAtConfirm() {
        long late = newUserId();
        var pending = payments.createOrder(late, "charge-1");
        buyMinimum(newUserId());
        buyMinimum(newUserId());

        assertThatThrownBy(() -> payments.confirm(late, "fake_late", pending.orderId(), 1))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("PAYMENT_LIMIT_REACHED"));
        assertThat(credits.balance(late)).isZero();
    }

    /** [3] 환불해도 승인된 횟수는 줄지 않는다 */
    @Test
    void refundsDoNotReopenTheCap() {
        var first = buyMinimum(newUserId());
        buyMinimum(newUserId());
        payments.refund(1, first.orderId(), 1, "환불");
        assertThat(payments.config().limitReached()).isTrue();
    }
}
