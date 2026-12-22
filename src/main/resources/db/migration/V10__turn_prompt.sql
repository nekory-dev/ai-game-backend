-- 개발자(관리자) 턴의 모델 요청 원문 보관. 최근 10턴만 유지하고 세션이 지워지면 함께 지운다.
-- 가리기 전 실제 텍스트가 들어 있으므로 관리자 전용 API 로만 읽는다.
CREATE TABLE turn_prompt (
    session_id   CHAR(36)    NOT NULL,
    seq          INT         NOT NULL,            -- 해당 턴 모델 메시지의 seq
    pass         TINYINT     NOT NULL,            -- 1 서사, 2 상태
    model        VARCHAR(64) NOT NULL,
    cache_used   BOOLEAN     NOT NULL,
    body         MEDIUMBLOB  NOT NULL,            -- gzip(JSON parts)
    counted_json TEXT        NULL,                -- 직접 센 토큰 (최초 조회 때 계산해 저장)
    created_at   BIGINT      NOT NULL,
    PRIMARY KEY (session_id, seq, pass),
    CONSTRAINT fk_turn_prompt_session FOREIGN KEY (session_id) REFERENCES game_session (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
