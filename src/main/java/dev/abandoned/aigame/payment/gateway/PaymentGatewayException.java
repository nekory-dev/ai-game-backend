package dev.abandoned.aigame.payment.gateway;

/** 결제사 호출 실패. retryable 이 true 면 결제 결과가 불명확한 일시 오류(시간 초과, 5xx)라 주문을 실패로 확정하지 않는다. */
public class PaymentGatewayException extends RuntimeException {
    private final String code;
    private final boolean retryable;

    public PaymentGatewayException(String code, String message, boolean retryable) {
        super(message);
        this.code = code;
        this.retryable = retryable;
    }

    public String code() { return code; }
    public boolean retryable() { return retryable; }
}
