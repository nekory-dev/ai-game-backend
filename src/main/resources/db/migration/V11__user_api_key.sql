-- V11__user_api_key.sql
-- 이용자가 등록한 Gemini API 키. 평문은 저장하지 않고 AES-256-GCM 암호문과 IV 만 저장한다 (마스터 키는 Secret Manager).
-- 계정을 삭제하면 함께 삭제된다 (보관 기간: 탈퇴 시까지).
CREATE TABLE user_api_key (
    user_id     BIGINT         NOT NULL PRIMARY KEY,
    ciphertext  VARBINARY(512) NOT NULL,          -- GCM 암호문 + 인증 태그 (AAD = 사용자 id)
    iv          BINARY(12)     NOT NULL,          -- 저장마다 새로 만드는 난수
    key_version INT            NOT NULL,          -- 암호화에 쓴 마스터 키 버전
    last4       CHAR(4)        NOT NULL,          -- 화면 표시용 끝 4자리 (키 식별용)
    created_at  BIGINT         NOT NULL,
    updated_at  BIGINT         NOT NULL,
    CONSTRAINT fk_user_api_key_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
