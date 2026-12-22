package dev.abandoned.aigame.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 한국어 원본과 영어 파일이 따로 어긋나지 않게 막는 검사.
 *
 * <p>영어 프롬프트(prompts/en/)와 영어 게임 데이터(game/en/)는 각각 _sources.json 에(언어 폴더 안의 같은 경로를 한국어 폴더 ko/ 와 대조) "이 번역이 기준으로 삼은 한국어 파일의 해시"를 가진다.
 * 한국어 원본을 고치면 해시가 달라져 이 검사가 실패하므로, 영어 파일을 읽어 맞춘 뒤 DRIFT_REWRITE=1 로 해시를 갱신한다 (읽었다는 표시).
 * 프롬프트는 구조(슬롯 토큰, 대문자 태그, 두 자리 이상 숫자)도 한국어와 같아야 한다.
 */
class LanguageDriftTest {

    private static final boolean REWRITE = "1".equals(System.getenv("DRIFT_REWRITE"));
    private static final Path MAIN = Path.of("src/main/resources");
    private static final Path PROMPTS = MAIN.resolve("prompts");
    private static final Path GAME = MAIN.resolve("game");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    /** 번역 언어 (한국어 원본이 아닌 언어). 폴더가 없는 언어는 건너뛴다 */
    private static final List<String> LANGUAGES = List.of("en", "ja");
    /** 한국어 원본이 없는 번역 전용 폴더 (응답 언어 지시문) */
    private static final String ENGLISH_ONLY_DIR = "directive/";

    private static final Pattern SLOT = Pattern.compile("\\$\\{[^}]+\\}|\\{\\{[A-Za-z0-9_.]+\\}\\}");
    /** 프로토콜 태그: 소문자 없이 대문자, 숫자, 밑줄, 점, 공백만으로 된 대괄호 표식 중 밑줄이나 콜론이 있는 것(KNOWN_CHARACTER_SPECS, LOG : ECHO_REVELATION). 번역된 라벨([ IMPORTANT ], 소문자 포함)은 제외 */
    private static final Pattern TAG = Pattern.compile("\\[(?=[^\\]]*[_:])\\s*[A-Z][A-Z0-9_. ]*(?::\\s*[A-Z0-9_. ]+)?\\s*\\]");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.])\\d{3,}(?!\\w)(?!\\.\\d)");

    private static String hash(Path file) throws Exception {
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
    }

    private static List<String> relativeFiles(Path root, String lang, List<String> skipPrefixes) throws IOException {
        Path base = root.resolve(lang);
        if (!Files.isDirectory(base)) return List.of();
        try (Stream<Path> all = Files.walk(base)) {
            return all.filter(Files::isRegularFile).map(p -> base.relativize(p).toString().replace('\\', '/'))
                    .filter(n -> !n.equals("_sources.json") && !n.startsWith(ENGLISH_ONLY_DIR)).sorted().toList();
        }
    }

    /** 영어 파일마다 한국어 원본의 현재 해시를 만든다 (원본이 없으면 null 대신 오류). */
    private static Map<String, String> currentHashes(Path root, String lang) throws Exception {
        Map<String, String> out = new TreeMap<>();
        for (String name : relativeFiles(root, lang, List.of())) {
            Path ko = root.resolve("ko").resolve(name);
            assertThat(Files.exists(ko)).as(lang + "/" + name + " 의 한국어 원본(" + ko + ")이 있어야 합니다").isTrue();
            out.put(name, hash(ko));
        }
        return out;
    }

    private static void checkManifest(Path root, String lang, String what) throws Exception {
        Path manifest = root.resolve(lang).resolve("_sources.json");
        Map<String, String> current = currentHashes(root, lang);
        if (REWRITE) {
            Files.createDirectories(manifest.getParent());
            Files.writeString(manifest, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(current) + "\n", StandardCharsets.UTF_8);
            System.out.println("DRIFT_REWRITE " + what + ": " + current.size() + " 건 갱신");
            return;
        }
        if (current.isEmpty() && !Files.exists(manifest)) return;
        assertThat(Files.exists(manifest)).as(what + " 영어 파일이 있으면 " + manifest + " 가 있어야 합니다 (DRIFT_REWRITE=1 로 만든다)").isTrue();
        Map<String, String> recorded = MAPPER.readValue(Files.readString(manifest, StandardCharsets.UTF_8), new TypeReference<TreeMap<String, String>>() {});
        List<String> stale = new ArrayList<>();
        for (var e : current.entrySet()) {
            String was = recorded.get(e.getKey());
            if (was == null) stale.add(e.getKey() + " (기록 없음: 새 영어 파일)");
            else if (!was.equals(e.getValue())) stale.add(e.getKey() + " (한국어 원본이 바뀜)");
        }
        for (String name : recorded.keySet()) if (!current.containsKey(name)) stale.add(name + " (기록은 있는데 영어 파일이 없음)");
        assertThat(stale).as(what + ": 한국어 원본과 영어 파일이 어긋났습니다. 영어 파일을 읽어 고친 뒤 DRIFT_REWRITE=1 ./gradlew test --tests '*LanguageDriftTest' 로 기록을 갱신하세요").isEmpty();
    }

    /** [1] 번역 프롬프트는 한국어 원본의 현재 해시를 기준으로 번역돼 있다 */
    @Test
    void translatedPromptsAreBasedOnTheCurrentKoreanOnes() throws Exception {
        for (String lang : LANGUAGES) checkManifest(PROMPTS, lang, "프롬프트 " + lang);
    }

    /** [2] 번역 게임 데이터는 한국어 원본의 현재 해시를 기준으로 번역돼 있다 */
    @Test
    void translatedGameDataIsBasedOnTheCurrentKoreanOnes() throws Exception {
        for (String lang : LANGUAGES) checkManifest(GAME, lang, "게임 데이터 " + lang);
    }

    private static List<String> tokens(Pattern p, String text) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) out.add(m.group().replaceAll("\\s+", " ").trim());
        return new ArrayList<>(new TreeSet<>(out));
    }

    /** [3] 번역 프롬프트는 슬롯 토큰, 대문자 태그와 표식, 세 자리 이상 숫자(호감도 기준 등)가 한국어 원본과 같다 */
    @Test
    void translatedPromptsKeepSlotsTagsAndThresholds() throws Exception {
        List<String> problems = new ArrayList<>();
        for (String lang : LANGUAGES) {
            for (String name : relativeFiles(PROMPTS, lang, List.of())) {
                String ko = Files.readString(PROMPTS.resolve("ko").resolve(name), StandardCharsets.UTF_8);
                String translated = Files.readString(PROMPTS.resolve(lang).resolve(name), StandardCharsets.UTF_8);
                for (var kind : Map.of("슬롯", SLOT, "태그", TAG, "숫자", NUMBER).entrySet()) {
                    List<String> a = tokens(kind.getValue(), ko);
                    List<String> b = tokens(kind.getValue(), translated);
                    if (!a.equals(b)) problems.add(lang + "/" + name + " " + kind.getKey() + " 한국어=" + a + " 번역=" + b);
                }
            }
        }
        assertThat(problems).as("번역 프롬프트의 구조가 한국어 원본과 다릅니다").isEmpty();
    }

    /** [4] 번역 프롬프트에는 한글이 없다 */
    @Test
    void translatedPromptsContainNoKorean() throws Exception {
        List<String> withKorean = new ArrayList<>();
        for (String lang : LANGUAGES) {
            for (String name : relativeFiles(PROMPTS, lang, List.of())) {
                if (Pattern.compile("[가-힣]").matcher(Files.readString(PROMPTS.resolve(lang).resolve(name), StandardCharsets.UTF_8)).find()) withKorean.add(lang + "/" + name);
            }
        }
        assertThat(withKorean).as("번역 프롬프트에 한글이 남아 있습니다").isEmpty();
    }
}
