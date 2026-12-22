-- 로그인 세션: 쿠키(cp_token)에는 무작위 토큰만 있고 서버는 그 SHA-256 해시를 저장한다 (DB 가 유출돼도 쓸 수 있는 토큰이 없다).
-- 로그아웃, 계정 정지, 권한 변경이 즉시 반영된다. 계정을 삭제하면 세션도 함께 삭제된다.
-- 기존 JWT 쿠키는 이 테이블에 없으므로 배포 직후 모두 만료로 처리된다 (일괄 로그아웃).
CREATE TABLE user_session (
    token_hash   CHAR(64)     NOT NULL PRIMARY KEY,
    user_id      BIGINT       NOT NULL,
    created_at   BIGINT       NOT NULL,           -- epoch ms
    last_seen_at BIGINT       NOT NULL,           -- epoch ms, 5분 간격으로만 갱신
    expires_at   BIGINT       NOT NULL,           -- epoch ms, 절대 만료
    user_agent   VARCHAR(200) NULL,               -- 기기 구분용, IP 는 저장하지 않는다
    CONSTRAINT fk_user_session_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_user_session_user (user_id),
    INDEX idx_user_session_expires (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
