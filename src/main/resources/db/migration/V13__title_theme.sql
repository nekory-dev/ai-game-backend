-- V13__title_theme.sql
-- 타이틀 화면 테마: 이용자가 고른 값이나 이스터에그가 발동(새로 해금, 모드 전환)할 때 가장 최근 값으로 기록한다.
-- NULL 이면 선택 없음이라 서버가 해금 시각이 가장 최근인 테마(같으면 Rowan), 해금이 없으면 기본 테마를 쓴다.
ALTER TABLE user_profile
    ADD COLUMN title_theme    VARCHAR(16) NULL,      -- DEFAULT | NOA | ROWAN (해금하지 않은 값은 서버가 무시)
    ADD COLUMN title_theme_at BIGINT      NULL;      -- 마지막으로 기록한 시각 (epoch ms)
