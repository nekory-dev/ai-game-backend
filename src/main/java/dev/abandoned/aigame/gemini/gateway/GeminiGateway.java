package dev.abandoned.aigame.gemini.gateway;

import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Gemini API 호출의 유일한 경계. 요청은 원본 Node 코드가 @google/genai SDK 에 넘기던 JSON 형태를 그대로 쓴다
 * (contents = [{role, parts}], config = {temperature, thinkingConfig, ...}).
 * 게임 로직을 SDK 와 분리하고 테스트에서 녹화된 응답을 재생하기 위함.
 */
public interface GeminiGateway {

    /** 후보 응답의 파트 하나. 텍스트가 아닌 파트는 {@code text} 가 null. */
    record ResponsePart(String text, boolean thought) {}

    /** @param elapsedMs 모델 호출 1회의 소요 시간(ms), 측정하지 않았으면 null */
    record Usage(Integer promptTokenCount, Integer candidatesTokenCount, Integer totalTokenCount, Integer cachedContentTokenCount, Long elapsedMs) {
        public Usage(Integer promptTokenCount, Integer candidatesTokenCount, Integer totalTokenCount, Integer cachedContentTokenCount) {
            this(promptTokenCount, candidatesTokenCount, totalTokenCount, cachedContentTokenCount, null);
        }
    }

    /**
     * 모델 응답 요약.
     *
     * @param candidatesPresent  {@code candidates} 필드 자체가 없으면 false
     * @param firstCandidate     {@code candidates} 가 비어 있으면 false
     * @param parts              {@code candidates[0].content} 의 파트 목록, content/parts 가 없으면 null
     */
    record Response(boolean candidatesPresent, boolean firstCandidate, List<ResponsePart> parts, Usage usage) {}

    record CacheInfo(String name, String displayName, String model) {}

    /**
     * [1] 모델 콘텐츠 생성 호출
     *
     * @param config 생성 설정, null 이면 SDK 기본값
     */
    Response generateContent(String model, ArrayNode contents, ObjectNode config);

    /** [2] 시스템 지침 컨텍스트 캐시 생성 (ttl 은 "300s" 형태) */
    CacheInfo createCache(String model, String displayName, String systemInstruction, String ttl);

    /** [3] 캐시 만료 시간 갱신 */
    void updateCacheTtl(String name, String ttl);

    /** [4] 캐시 목록 조회 */
    List<CacheInfo> listCaches();

    /** [5] 캐시 전체를 JSON 으로 조회 (관리자 개발 패널용) */
    JsonNode listCachesRaw();

    /** [6] 텍스트 임베딩 벡터 생성 */
    List<Double> embed(String model, String text);

    /**
     * [7] 요청 입력 토큰 수 직접 계산 (비용 계산용 응답 usage 와 독립된 검증용)
     *
     * @param systemInstruction 시스템 지침 본문, 없으면 null
     * @return 총 입력 토큰, 계산하지 못하면 null
     */
    default Integer countTokens(String model, ArrayNode contents, String systemInstruction) { return null; }
}
