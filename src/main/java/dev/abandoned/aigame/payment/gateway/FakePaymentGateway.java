package dev.abandoned.aigame.payment.gateway;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 로컬과 테스트 전용 가짜 결제사. 실제 결제 없이 "fake_" 로 시작하는 결제 키를 승인하고, "fake_fail" 로 시작하면 거절한다.
 * 상태는 메모리에만 있어 재시작하면 사라진다. prod 에서 결제를 켜면 기동 단계에서 거부된다 (ConfigValidation).
 */
@Component
@ConditionalOnProperty(name = "app.payment.provider", havingValue = "fake", matchIfMissing = true)
public class FakePaymentGateway implements PaymentGateway {

    public static final String NAME = "fake";

    private record Entry(String orderId, long amountKrw, long canceledKrw) {}

    private final Map<String, Entry> payments = new ConcurrentHashMap<>();

    @Override
    public String name() { return NAME; }

    @Override
    public ConfirmResult confirm(String paymentKey, String orderId, long amountKrw) {
        if (paymentKey == null || !paymentKey.startsWith("fake_")) {
            throw new PaymentGatewayException("INVALID_PAYMENT_KEY", "가짜 결제 키가 아닙니다.", false);
        }
        if (paymentKey.startsWith("fake_fail")) {
            throw new PaymentGatewayException("FAKE_REJECTED", "가짜 결제사가 결제를 거절했습니다.", false);
        }
        payments.put(paymentKey, new Entry(orderId, amountKrw, 0));
        return new ConfirmResult(paymentKey, orderId, amountKrw, "FAKE", "https://fake.invalid/receipt/" + orderId);
    }

    @Override
    public PaymentInfo lookup(String paymentKey) {
        Entry e = payments.get(paymentKey);
        if (e == null) throw new PaymentGatewayException("NOT_FOUND", "결제 내역이 없습니다.", false);
        return new PaymentInfo(paymentKey, e.orderId(), e.canceledKrw() >= e.amountKrw() ? "CANCELED" : "DONE", e.amountKrw(), e.canceledKrw());
    }

    @Override
    public CancelResult cancel(String paymentKey, long amountKrw, String reason) {
        Entry e = payments.get(paymentKey);
        if (e == null) throw new PaymentGatewayException("NOT_FOUND", "결제 내역이 없습니다.", false);
        if (e.canceledKrw() + amountKrw > e.amountKrw()) {
            throw new PaymentGatewayException("EXCEEDS_AMOUNT", "취소 가능 금액을 넘었습니다.", false);
        }
        payments.put(paymentKey, new Entry(e.orderId(), e.amountKrw(), e.canceledKrw() + amountKrw));
        return new CancelResult("fake_cancel_" + UUID.randomUUID(), amountKrw);
    }
}
