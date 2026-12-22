-- 크레딧 단위를 원에서 크레딧로 바꾸고 (1원 = 10 크레딧, 환산은 앱 설정), 결제 주문과 환불 테이블을 추가한다.
-- V7 의 credit_* 컬럼 이름만 바꾸며 데이터 변환은 하지 않는다 (V7 은 아직 쓰이지 않았다).

ALTER TABLE credit_account RENAME COLUMN balance_krw TO balance_credits;
ALTER TABLE credit_ledger  RENAME COLUMN delta_krw TO delta_credits;

-- 결제 주문: 서버가 금액을 정해 만들고, 결제사 승인 뒤 한 트랜잭션에서 크레딧을 지급한다. users 에 FK 를 두지 않음 (결제 기록은 계정 삭제 뒤에도 보관).
CREATE TABLE payment_order (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id        CHAR(36)     NOT NULL,
    user_id         BIGINT       NOT NULL,
    product_code    VARCHAR(32)  NOT NULL,
    amount_krw      BIGINT       NOT NULL,           -- 결제 금액 (원)
    granted_credits   BIGINT       NOT NULL,           -- 승인 시 지급할 크레딧
    status          VARCHAR(16)  NOT NULL,           -- CREATED | APPROVED | FAILED | EXPIRED | REFUNDED | PARTIAL_REFUNDED
    provider        VARCHAR(16)  NOT NULL,
    payment_key     VARCHAR(200) NULL,
    method          VARCHAR(32)  NULL,
    receipt_url     VARCHAR(500) NULL,
    failure_code    VARCHAR(64)  NULL,
    failure_message VARCHAR(300) NULL,
    created_at      BIGINT       NOT NULL,
    approved_at     BIGINT       NULL,
    updated_at      BIGINT       NOT NULL,
    CONSTRAINT uq_payment_order_order_id UNIQUE (order_id),
    CONSTRAINT uq_payment_order_payment_key UNIQUE (payment_key),
    INDEX idx_payment_order_user (user_id, created_at),
    INDEX idx_payment_order_status (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 환불 기록: 회수한 크레딧와 결제사 취소 결과
CREATE TABLE payment_refund (
    id                 BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id           CHAR(36)     NOT NULL,
    amount_krw         BIGINT       NOT NULL,
    credits_clawed      BIGINT       NOT NULL,
    reason             VARCHAR(200) NOT NULL DEFAULT '',
    status             VARCHAR(16)  NOT NULL,        -- PENDING | DONE | FAILED
    requested_by       BIGINT       NOT NULL,        -- 관리자 users.id
    provider_cancel_key VARCHAR(200) NULL,
    created_at         BIGINT       NOT NULL,
    INDEX idx_payment_refund_order (order_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
