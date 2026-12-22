package dev.abandoned.aigame.config;

import java.util.List;

/** API 키 값의 설정 여부 판정. 공백이거나 예제 파일의 자리표시자 값이면 미설정으로 취급. */
final class ApiKeyFilter {
    private static final List<String> PLACEHOLDERS = List.of("MY_GEMINI_API_KEY", "YOUR_API_KEY");

    private ApiKeyFilter() {}

    /**
     * [1] API 키 사용 가능 여부 판정
     *
     * @param key 검사할 키 값 (null 허용)
     * @return null, 공백, 자리표시자 포함이면 false
     */
    static boolean usable(String key) {
        return key != null && !key.isBlank() && PLACEHOLDERS.stream().noneMatch(key::contains);
    }
}
