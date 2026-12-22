package dev.abandoned.aigame.vectors.dto;

/** 벡터 통계 응답 (전체/모델/사용자/양자화 건수, 추정 총 크기). */
public record VectorStats(int count, int modelCount, int userCount, int quantizedCount, long totalSize) {}
