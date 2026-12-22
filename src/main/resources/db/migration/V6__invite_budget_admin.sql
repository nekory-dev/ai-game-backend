-- 초대 코드, 가입 신청, 사용량(비용) 기록, 관리자 감사 로그, 계정 비활성화 플래그.
-- 비용 통제: 턴마다 모델 호출 비용을 usage_log 에 쌓고, 사용자별 일일 한도와 서비스 월 한도를 이 합계로 판정.

-- 초대 코드: 원문은 저장하지 않고 SHA-256 해시만 보관 (발급 응답에서 한 번만 노출)
CREATE TABLE invite_code (
    id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    code_hash  CHAR(64)     NOT NULL,
    note       VARCHAR(100) NOT NULL DEFAULT '',   -- 누구에게 준 코드인지 메모
    -- 신청 승인으로 만든 코드는 신청한 이메일에만 쓸 수 있다 (NULL 이면 누구나). users.email 과 같은 collation 으로 대소문자 무시.
    email      VARCHAR(254) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL,
    max_uses   INT          NOT NULL DEFAULT 1,
    used_count INT          NOT NULL DEFAULT 0,
    expires_at BIGINT       NULL,                  -- epoch ms, NULL 이면 만료 없음
    revoked    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_by BIGINT       NULL,
    created_at BIGINT       NOT NULL,
    CONSTRAINT uq_invite_code_hash UNIQUE (code_hash)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 가입 신청: 신청 -> 관리자 승인 -> 코드 발급과 메일 발송 -> 가입. 신청 단계에서는 계정이나 메일이 만들어지지 않는다.
-- 이메일당 신청은 하나이고, 거절된 신청은 다시 신청하면 갱신한다.
CREATE TABLE signup_request (
    id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email      VARCHAR(254) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
    note       VARCHAR(200) NOT NULL DEFAULT '',   -- 신청자가 적은 이름이나 메모
    status     VARCHAR(16)  NOT NULL DEFAULT 'pending',   -- pending | approved | rejected
    invite_id  BIGINT       NULL,                  -- 승인으로 발급한 코드
    decided_by BIGINT       NULL,
    decided_at BIGINT       NULL,
    created_at BIGINT       NOT NULL,
    CONSTRAINT uq_signup_request_email UNIQUE (email),
    INDEX idx_signup_request_status (status, created_at),
    CONSTRAINT fk_signup_request_invite FOREIGN KEY (invite_id) REFERENCES invite_code (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 어느 계정이 어느 초대 코드로 가입했는지 (계정당 한 번)
CREATE TABLE invite_use (
    invite_id BIGINT NOT NULL,
    user_id   BIGINT NOT NULL,
    used_at   BIGINT NOT NULL,
    PRIMARY KEY (user_id),
    INDEX idx_invite_use_invite (invite_id),
    CONSTRAINT fk_invite_use_invite FOREIGN KEY (invite_id) REFERENCES invite_code (id) ON DELETE CASCADE,
    CONSTRAINT fk_invite_use_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 모델 호출 1회(패스)당 한 행. 비용 이력은 계정이나 게임을 지워도 남아야 하므로 FK 를 두지 않음.
-- cost_micro_usd: 단가표로 환산한 추정 비용 (1 = 0.000001 USD). 원화 환산은 조회 시 환율 설정으로 계산.
CREATE TABLE usage_log (
    id             BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id        BIGINT      NOT NULL,
    session_id     CHAR(36)    NOT NULL,
    pass_no        TINYINT     NOT NULL,           -- 1 = 서사 패스, 2 = 상태 패스
    model          VARCHAR(64) NOT NULL,
    prompt_tokens  INT         NOT NULL DEFAULT 0,
    cached_tokens  INT         NOT NULL DEFAULT 0,
    output_tokens  INT         NOT NULL DEFAULT 0,
    thought_tokens INT         NOT NULL DEFAULT 0,
    cost_micro_usd BIGINT      NOT NULL,
    created_at     BIGINT      NOT NULL,
    INDEX idx_usage_log_user_time (user_id, created_at),
    INDEX idx_usage_log_time (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 관리자 행위 기록. detail 에는 비밀과 스토리 본문을 넣지 않음.
CREATE TABLE admin_audit_log (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    admin_user_id BIGINT       NOT NULL,
    action        VARCHAR(48)  NOT NULL,
    target_type   VARCHAR(32)  NULL,
    target_id     VARCHAR(64)  NULL,
    detail        VARCHAR(500) NULL,
    ip            VARCHAR(64)  NULL,
    created_at    BIGINT       NOT NULL,
    INDEX idx_admin_audit_time (created_at),
    INDEX idx_admin_audit_admin (admin_user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 비활성화된 계정은 로그인과 API 사용 불가 (기존 계정은 모두 활성)
ALTER TABLE users ADD COLUMN disabled BOOLEAN NOT NULL DEFAULT FALSE;
