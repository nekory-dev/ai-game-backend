package dev.abandoned.aigame.game;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 프롬프트 작성 중인 게임 언어. 프롬프트를 만드는 스레드 안에서 {@link #use(String)} 로 범위를 열면 로더가 그 언어의 덮어쓰기 파일
 * (resources/prompts/{언어}/{용도}/이름.txt)을 먼저 읽고, 없으면 한국어(resources/prompts/ko/) 파일을 쓴다. 기본 언어(ko)는 어떤 덮어쓰기도 읽지 않아 출력이 바뀌지 않는다.
 * 응답 언어 지시문(response-language 계열)도 같은 폴더에서 읽으며 파일이 없으면 빈 문자열이다.
 */
public final class PromptLanguage {
    public static final String DEFAULT = "ko";
    private static final Pattern CODE = Pattern.compile("[a-z]{2,8}");
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();
    /** 경로별 원문 보관 (파일이 없으면 빈 문자열) */
    private static final Map<String, String> FILES = new ConcurrentHashMap<>();

    /** try-with-resources 범위. 닫으면 이전 언어로 되돌린다. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    private PromptLanguage() {
    }

    /**
     * [1] 언어 범위 열기
     *
     * @param lang 언어 코드 (없거나 형식이 틀리면 기본 언어)
     */
    public static Scope use(String lang) {
        String previous = CURRENT.get();
        CURRENT.set(normalize(lang));
        return () -> {
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        };
    }

    /** 시험용: 언어 범위 밖에서 언어를 읽을 때 부르는 감시자 (운영에서는 null) */
    private static volatile java.util.function.Consumer<Throwable> unscopedReadListener;

    /** [2-1] 시험용 감시자 등록 (null 이면 해제). 범위 밖 읽기는 언어 연결을 빠뜨린 곳이라 시험이 잡는다. */
    public static void watchUnscopedReads(java.util.function.Consumer<Throwable> listener) {
        unscopedReadListener = listener;
    }

    /** [2] 지금 범위의 언어 (범위 밖이면 기본 언어) */
    public static String current() {
        String lang = CURRENT.get();
        if (lang != null) return lang;
        java.util.function.Consumer<Throwable> watcher = unscopedReadListener;
        if (watcher != null) watcher.accept(new Throwable());
        return DEFAULT;
    }

    /**
     * [3] 덮어쓰기 파일 원문 조회
     *
     * @param path prompts/{언어}/ 아래 경로 (확장자 제외, 예: gemini/analyze-custom-character, static/1)
     * @return 기본 언어이거나 파일이 없으면 null
     */
    public static String override(String path) {
        String lang = current();
        if (lang.equals(DEFAULT)) return null;
        String text = FILES.computeIfAbsent(lang + "/" + path, key -> read("prompts/" + key + ".txt"));
        return text.isEmpty() ? null : text;
    }

    /**
     * [4] 응답 언어 지시문 (없으면 빈 문자열)
     *
     * @param name 지시문 이름 (response-language, response-language-reminder, response-language-plain)
     */
    public static String directive(String name) {
        String text = override("directive/" + name);
        return text == null ? "" : text;
    }

    /**
     * [3-1] 템플릿 이름의 파일 경로 (확장자 제외): static-1 -> static/1, dynamic-rules -> dynamic/rules, status-3 -> status/3
     *
     * @param name 템플릿 이름 (static-, dynamic-, status- 로 시작)
     */
    public static String pathOf(String name) {
        return name.replaceFirst("^(static|dynamic|status)-", "$1/");
    }

    private static String normalize(String lang) {
        if (lang == null) return DEFAULT;
        String code = lang.trim().toLowerCase();
        return CODE.matcher(code).matches() ? code : DEFAULT;
    }

    private static String read(String resource) {
        try (InputStream in = PromptLanguage.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read prompt file " + resource, e);
        }
    }
}
