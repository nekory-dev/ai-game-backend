package dev.abandoned.aigame.vectors.dto;

/** 장기 기억 검색 결과 1건 (임베딩 제외, 점수 포함). 턴 프롬프트 주입과 개발자 모니터용. */
public record ScoredMemory(String id, String role, String content, double score) {}
