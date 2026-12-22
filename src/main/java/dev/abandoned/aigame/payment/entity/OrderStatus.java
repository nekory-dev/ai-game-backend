package dev.abandoned.aigame.payment.entity;

/** 결제 주문 상태. CREATED 만 승인 대상이고 나머지는 종결 상태 (APPROVED 는 환불로 이어질 수 있음). */
public enum OrderStatus {
    CREATED, APPROVED, FAILED, EXPIRED, REFUNDED, PARTIAL_REFUNDED;

    /** 승인되어 크레딧이 지급된 적이 있는 상태 */
    public boolean wasApproved() {
        return this == APPROVED || this == REFUNDED || this == PARTIAL_REFUNDED;
    }
}
