package dev.abandoned.aigame.gemini.service;

import java.util.function.Supplier;

/** Gemini API 호출을 타임아웃과 일시 오류 재시도 정책으로 실행하는 명세. */
public interface GeminiCallExecutor {

    /** [1] 호출 실행 (타임아웃, 일시 오류 시 재시도) */
    <T> T execute(Supplier<T> call);
}
