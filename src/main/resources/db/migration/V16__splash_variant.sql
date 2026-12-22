-- V16__splash_variant.sql
-- 시작 화면 종류: 이용자가 고른 값. NULL 이면 선택 없음이라 서버가 선택 가능한 것 중 가장 늦게 해금되는 것을 쓴다.
ALTER TABLE user_profile
    ADD COLUMN splash_variant VARCHAR(16) NULL;      -- poster | indoor | live2d (선택 가능하지 않은 값은 서버가 무시)
