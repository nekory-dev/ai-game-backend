package dev.abandoned.aigame.gemini.template;

import dev.abandoned.aigame.game.PromptLanguage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 클래스패스 prompts/ko/gemini 아래의 템플릿 파일(이름.txt) 로더. 읽은 원문은 이름별로 캐시. */
@Component
public class ClasspathGeminiTemplates implements GeminiTemplates {
    private static final Pattern SLOT = Pattern.compile("\\{\\{([A-Za-z0-9_]+)}}");
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    /**
     * [1] 템플릿 원문 조회 (최초 1회 클래스패스에서 읽어 캐시)
     *
     * @param name 템플릿 이름 (확장자 제외)
     * @return UTF-8 원문
     * @throws IllegalStateException 템플릿 파일이 없거나 읽기 실패 시 발생
     */
    @Override
    public String raw(String name) {
        String localized = PromptLanguage.override("gemini/" + name);   // 게임 언어의 덮어쓰기 파일이 있으면 우선
        if (localized != null) return localized;
        return cache.computeIfAbsent(name, n -> {
            try (InputStream in = ClasspathGeminiTemplates.class.getClassLoader().getResourceAsStream("prompts/ko/gemini/" + n + ".txt")) {
                if (in == null) throw new IllegalStateException("Missing prompt template " + n);
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * [2] 템플릿 슬롯 치환 (한 번만 훑음)
     *
     * 치환된 값 안의 슬롯 표기는 다시 해석하지 않는다.
     *
     * @param values 슬롯 이름별 값
     * @throws IllegalStateException 값이 없는 슬롯이 있으면 발생
     */
    @Override
    public String render(String name, Map<String, String> values) {
        String template = raw(name);
        Matcher m = SLOT.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String v = values.get(m.group(1));
            if (v == null) throw new IllegalStateException("Template " + name + " has no value for {{" + m.group(1) + "}}");
            sb.append(template, last, m.start()).append(v);
            last = m.end();
        }
        return sb.append(template, last, template.length()).toString();
    }
}
