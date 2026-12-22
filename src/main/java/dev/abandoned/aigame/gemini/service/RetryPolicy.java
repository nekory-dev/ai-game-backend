package dev.abandoned.aigame.gemini.service;

/** 재시도/타임아웃 설정. 운영 기본값은 원본과 동일 (타임아웃 120초, 재시도 2회, 1초부터 두 배씩 증가하는 대기). */
public record RetryPolicy(long timeoutMs, long initialDelayMs) {
    public static RetryPolicy standard() { return new RetryPolicy(120_000, 1000); }
}
