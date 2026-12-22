package dev.abandoned.aigame.game;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 프롬프트 템플릿 로더. resources/prompts/ko/{용도}/ 폴더의 이름별 txt 파일을 UTF-8 원문 그대로(트림 없음) 읽고 키 토큰을 치환한다.
 * 치환은 단일 패스라 삽입된 값은 다시 스캔하지 않는다. 값이 없는 토큰은 예외 처리 (깨진 프롬프트 전송 방지).
 */
final class PromptTemplates {
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    /**
     * [1] 템플릿 파일 로드 (이름별 캐시)
     *
     * @param name 확장자 제외 템플릿 이름
     * @throws IllegalStateException 파일 없음 또는 읽기 실패 시 발생
     */
    String load(String name) {
        String path = PromptLanguage.pathOf(name);
        String localized = PromptLanguage.override(path);   // 게임 언어의 덮어쓰기 파일이 있으면 우선
        if (localized != null) return localized;
        return cache.computeIfAbsent(name, n -> {
            try (InputStream in = PromptTemplates.class.getClassLoader().getResourceAsStream("prompts/ko/" + path + ".txt")) {
                if (in == null) throw new IllegalStateException("Missing prompt template: " + n);
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read prompt template " + n, e);
            }
        });
    }

    String raw(String name) {
        return load(name);
    }

    /**
     * [2] 템플릿 토큰 치환
     *
     * @param name 템플릿 이름
     * @param values 토큰 키 -> 치환 값
     * @return 치환 완료 문자열
     * @throws IllegalStateException 닫히지 않은 토큰 또는 값 없는 토큰이 있을 때 발생
     */
    String render(String name, Map<String, String> values) {
        String t = load(name);
        StringBuilder sb = new StringBuilder(t.length() + 256);
        int i = 0;
        while (true) {
            int s = t.indexOf("${", i);
            if (s < 0) {
                sb.append(t, i, t.length());
                return sb.toString();
            }
            int e = t.indexOf('}', s);
            if (e < 0) throw new IllegalStateException("Unterminated token in template " + name);
            String key = t.substring(s + 2, e);
            String v = values.get(key);
            if (v == null) throw new IllegalStateException("No value for ${" + key + "} in template " + name);
            sb.append(t, i, s).append(v);
            i = e + 1;
        }
    }
}
