-- 계정 프로필(닉네임, 식별 번호, 생년월일)과 약관 동의 기록.
-- 닉네임은 중복 가능하고 (닉네임, 식별 번호) 조합이 유일하다. 생년월일은 선택 입력이며 나중에 성인 인증과 연결할 자리.
-- 이 값들은 게임과 AI 호출에 쓰이지 않고 계정 표시와 관리용으로만 쓴다.

CREATE TABLE user_profile (
    user_id               BIGINT       NOT NULL PRIMARY KEY,
    nickname              VARCHAR(16)  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
    tag                   CHAR(4)      NOT NULL,            -- 1000~9999, 닉네임을 바꿔도 유지하고 같은 닉네임과 겹칠 때만 새로 뽑는다
    birth_date            DATE         NULL,                -- 본인이 입력한 값 (인증된 값이 아님)
    birth_date_updated_at BIGINT       NULL,                -- epoch ms, 입력과 수정 시각
    created_at            BIGINT       NOT NULL,
    updated_at            BIGINT       NOT NULL,
    CONSTRAINT uq_user_profile_nickname_tag UNIQUE (nickname, tag),
    CONSTRAINT fk_user_profile_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 기존 계정: 기본 닉네임과 중복 없는 번호를 배정
INSERT INTO user_profile (user_id, nickname, tag, created_at, updated_at)
SELECT id, 'NOMAD', LPAD(1000 + ((ROW_NUMBER() OVER (ORDER BY id) - 1) MOD 9000), 4, '0'), created_at, created_at FROM users;

-- 약관 동의 기록: 동의한 약관 버전과 시각. 계정을 삭제해도 동의 사실은 남기므로 users 에 FK 를 두지 않는다.
CREATE TABLE terms_agreement (
    id            BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id       BIGINT      NOT NULL,
    terms_version VARCHAR(32) NOT NULL,
    agreed_at     BIGINT      NOT NULL,
    INDEX idx_terms_agreement_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
