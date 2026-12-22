package dev.abandoned.aigame.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 환불 기록 (payment_refund). PENDING 으로 만든 뒤 크레딧 회수와 결제사 취소가 끝나면 DONE, 실패하면 FAILED. */
@Entity
@Table(name = "payment_refund")
public class PaymentRefund {

    public static final String PENDING = "PENDING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, length = 36, updatable = false)
    private String orderId;

    @Column(name = "amount_krw", nullable = false, updatable = false)
    private long amountKrw;

    @Column(name = "credits_clawed", nullable = false, updatable = false)
    private long creditsClawed;

    @Column(nullable = false, length = 200, updatable = false)
    private String reason;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;

    @Column(name = "provider_cancel_key", length = 200)
    private String providerCancelKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt;

    protected PaymentRefund() {
    }

    public PaymentRefund(String orderId, long amountKrw, long creditsClawed, String reason, long requestedBy, long now) {
        this.orderId = orderId;
        this.amountKrw = amountKrw;
        this.creditsClawed = creditsClawed;
        this.reason = reason == null ? "" : reason;
        this.requestedBy = requestedBy;
        this.status = PENDING;
        this.createdAt = now;
    }

    /** [1] 환불 완료 처리 */
    public void markDone(String cancelKey) {
        this.status = DONE;
        this.providerCancelKey = cancelKey;
    }

    /** [2] 환불 실패 처리 */
    public void markFailed() {
        this.status = FAILED;
    }

    public Long getId() { return id; }
    public String getOrderId() { return orderId; }
    public long getAmountKrw() { return amountKrw; }
    public long getCreditsClawed() { return creditsClawed; }
    public String getReason() { return reason; }
    public String getStatus() { return status; }
    public long getRequestedBy() { return requestedBy; }
    public String getProviderCancelKey() { return providerCancelKey; }
    public long getCreatedAt() { return createdAt; }
}
