package dev.abandoned.aigame.config;

import java.util.Optional;

/** Gemini API 키 조회 계약 (Node 서버와 동일한 규칙). 구현체는 app.secrets.provider 로 선택. */
public interface ApiKeyResolver {
    /**
     * [1] Gemini API 키 조회
     *
     * @return 사용 가능한 키, 없으면 빈 Optional
     */
    Optional<String> geminiKey();

    /**
     * [2] 키 설정 여부 판정
     *
     * @return 키가 있으면 true
     */
    default boolean hasKey() {
        return geminiKey().isPresent();
    }
}
