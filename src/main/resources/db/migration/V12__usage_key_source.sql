-- V12__usage_key_source.sql
-- 모델 호출에 쓴 키의 출처: SERVER(서비스 키), USER(이용자가 등록한 키).
-- USER 호출은 서비스 비용이 아니므로 한도 합계와 크레딧 차감에서 제외한다. 기존 행은 모두 SERVER.
ALTER TABLE usage_log ADD COLUMN key_source VARCHAR(8) NOT NULL DEFAULT 'SERVER';
