package dev.abandoned.aigame.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 가짜 결제사의 전체 금액 상한 (여기서는 1원, 횟수 상한은 넉넉히). 열려 있는 상품이 늘어도 시험 결제 총액은 이 값을 넘지 않는다. */
@TestPropertySource(properties = {"app.payment.fake-max-payments=100", "app.payment.fake-max-total-krw=1"})
class PaymentAmountLimitTest extends PaymentTestSupport {

    /** [1] 합계가 상한에 닿으면 이후 주문은 거절 */
    @Test
    void theGlobalAmountIsCapped() {
        buyMinimum(newUserId());
        assertThat(payments.config().limitReached()).isTrue();
        assertThatThrownBy(() -> payments.createOrder(newUserId(), "charge-1"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("PAYMENT_LIMIT_REACHED"));
    }
}
