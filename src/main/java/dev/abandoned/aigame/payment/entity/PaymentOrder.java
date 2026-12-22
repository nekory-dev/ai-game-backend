package dev.abandoned.aigame.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 결제 주문 (payment_order). 금액과 지급 크레딧은 서버가 정하고 승인 시 브라우저가 보낸 금액과 비교한다. */
@Entity
@Table(name = "payment_order")
public class PaymentOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, length = 36, updatable = false)
    private String orderId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private long userId;

    @Column(name = "product_code", nullable = false, length = 32, updatable = false)
    private String productCode;

    @Column(name = "amount_krw", nullable = false, updatable = false)
    private long amountKrw;

    @Column(name = "granted_credits", nullable = false, updatable = false)
    private long grantedCredits;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrderStatus status;

    @Column(nullable = false, length = 16, updatable = false)
    private String provider;

    @Column(name = "payment_key", length = 200)
    private String paymentKey;

    @Column(length = 32)
    private String method;

    @Column(name = "receipt_url", length = 500)
    private String receiptUrl;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "failure_message", length = 300)
    private String failureMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt;

    @Column(name = "approved_at")
    private Long approvedAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    protected PaymentOrder() {
    }

    public PaymentOrder(String orderId, long userId, String productCode, long amountKrw, long grantedCredits, String provider, long now) {
        this.orderId = orderId;
        this.userId = userId;
        this.productCode = productCode;
        this.amountKrw = amountKrw;
        this.grantedCredits = grantedCredits;
        this.provider = provider;
        this.status = OrderStatus.CREATED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** [0] 결제사 승인 호출 전에 결제 키를 기록 (승인 뒤 서버가 죽어도 대사가 이 키로 결제사에 조회) */
    public void attachPaymentKey(String paymentKey, long now) {
        this.paymentKey = paymentKey;
        this.updatedAt = now;
    }

    /** [1] 승인 완료 처리 (결제 키, 수단, 영수증 기록) */
    public void markApproved(String paymentKey, String method, String receiptUrl, long now) {
        this.status = OrderStatus.APPROVED;
        this.paymentKey = paymentKey;
        this.method = method;
        this.receiptUrl = receiptUrl;
        this.approvedAt = now;
        this.updatedAt = now;
    }

    /** [2] 결제사 거절 처리 */
    public void markFailed(String code, String message, long now) {
        this.status = OrderStatus.FAILED;
        this.failureCode = truncate(code, 64);
        this.failureMessage = truncate(message, 300);
        this.updatedAt = now;
    }

    /** [3] 미결제 주문 만료 처리 */
    public void markExpired(long now) {
        this.status = OrderStatus.EXPIRED;
        this.updatedAt = now;
    }

    /** [4] 환불 반영 상태로 변경 */
    public void markRefunded(boolean full, long now) {
        this.status = full ? OrderStatus.REFUNDED : OrderStatus.PARTIAL_REFUNDED;
        this.updatedAt = now;
    }

    private static String truncate(String v, int max) {
        return v == null ? null : v.length() <= max ? v : v.substring(0, max);
    }

    public Long getId() { return id; }
    public String getOrderId() { return orderId; }
    public long getUserId() { return userId; }
    public String getProductCode() { return productCode; }
    public long getAmountKrw() { return amountKrw; }
    public long getGrantedCredits() { return grantedCredits; }
    public OrderStatus getStatus() { return status; }
    public String getProvider() { return provider; }
    public String getPaymentKey() { return paymentKey; }
    public String getMethod() { return method; }
    public String getReceiptUrl() { return receiptUrl; }
    public String getFailureCode() { return failureCode; }
    public String getFailureMessage() { return failureMessage; }
    public long getCreatedAt() { return createdAt; }
    public Long getApprovedAt() { return approvedAt; }
    public long getUpdatedAt() { return updatedAt; }
}
