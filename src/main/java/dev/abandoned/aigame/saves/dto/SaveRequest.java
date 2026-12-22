package dev.abandoned.aigame.saves.dto;

import dev.abandoned.aigame.common.ApiException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장 요청 본문 {"data": "SaveData JSON 문자열"}. {@code data} 를 JsonNode 로 받아 문자열이 아닌 값 (예: 숫자) 을
 * 묵시적 변환 없이 거부 (zod 동작과 동일).
 */
public record SaveRequest(JsonNode data) {

    public static final int MAX_LENGTH = 9_000_000;

    private static final ObjectMapper STRICT_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    /**
     * [1] 저장 데이터 문자열 검증 후 반환
     *
     * 문자열이어야 하고, 길이 MAX_LENGTH (9,000,000자) 이하, JSON 으로 파싱 가능해야 함. 원문 그대로 반환.
     *
     * @throws ApiException 400 필수값 누락, 문자열 아님, 길이 초과, JSON 형식 오류 시 발생
     */
    public String text() {
        if (data == null || data.isNull() || data.isMissingNode()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "data: Required");
        }
        if (!data.isString()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "data: Invalid input: expected string");
        }
        String s = data.asString();
        if (s.length() > MAX_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "data: Too big: expected string to have <=9000000 characters");
        }
        if (!isValidJson(s)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "data: data must be valid JSON");
        }
        return s;
    }

    /** [2] JSON 유효성 판정 (공백 문자열 불허, 뒤따르는 토큰이 있으면 무효) */
    private static boolean isValidJson(String s) {
        if (s.isBlank()) return false;
        try {
            STRICT_JSON.readValue(s, JsonNode.class);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
