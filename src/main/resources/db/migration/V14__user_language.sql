-- V14__user_language.sql
-- 계정 언어: 이용자가 고른 화면 언어. 새 게임을 만들 때 이 값이 게임의 언어로 고정된다.
-- NULL 이면 아직 정하지 않은 것이라 클라이언트가 현재 쓰는 언어를 처음 로그인 때 저장한다.
ALTER TABLE user_profile
    ADD COLUMN language VARCHAR(8) NULL;      -- ko | en | ja (서버가 지원하는 언어만 저장)
