-- V7__credit_ledger.sql
-- 크레딧 잔액 테이블 및 원장(Ledger) 테이블 생성

CREATE TABLE credit_account (
                                user_id     BIGINT NOT NULL,
                                balance_krw BIGINT NOT NULL DEFAULT 0,
                                version     BIGINT NOT NULL DEFAULT 0,
                                updated_at  BIGINT NOT NULL,
                                PRIMARY KEY (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE credit_ledger (
                               id            BIGINT NOT NULL AUTO_INCREMENT,
                               user_id       BIGINT NOT NULL,
                               delta_krw     BIGINT NOT NULL,
                               type          VARCHAR(16) NOT NULL,
                               ref_type      VARCHAR(16) NOT NULL,
                               ref_id        VARCHAR(64) NOT NULL,
                               balance_after BIGINT NOT NULL,
                               memo          VARCHAR(200) NOT NULL DEFAULT '',
                               created_at    BIGINT NOT NULL,
                               PRIMARY KEY (id),
                               CONSTRAINT uq_credit_ledger_ref UNIQUE (type, ref_type, ref_id),
                               INDEX idx_credit_ledger_user (user_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;