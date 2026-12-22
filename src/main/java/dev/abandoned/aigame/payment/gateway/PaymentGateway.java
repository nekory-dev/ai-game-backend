package dev.abandoned.aigame.payment.gateway;

/** 결제사 경계. 결제사 API 는 이 인터페이스 구현체 안에만 둔다. */
public interface PaymentGateway {

    record ConfirmResult(String paymentKey, String orderId, long amountKrw, String method, String receiptUrl) {}

    record PaymentInfo(String paymentKey, String orderId, String status, long amountKrw, long canceledKrw) {}

    record CancelResult(String cancelKey, long canceledKrw) {}

    /** [1] 결제사 식별 이름 (payment_order.provider 에 기록) */
    String name();

    /** [2] 결제 승인. 거절, 금액 불일치 시 PaymentGatewayException */
    ConfirmResult confirm(String paymentKey, String orderId, long amountKrw);

    /** [3] 결제 조회 (대사) */
    PaymentInfo lookup(String paymentKey);

    /** [4] 결제 취소. amountKrw 가 결제 금액보다 작으면 부분 취소 */
    CancelResult cancel(String paymentKey, long amountKrw, String reason);
}
