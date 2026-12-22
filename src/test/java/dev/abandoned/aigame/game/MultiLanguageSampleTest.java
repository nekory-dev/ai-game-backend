package dev.abandoned.aigame.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 다국어 구조 검증(샘플 데이터 기준): 언어별 게임 데이터가 한국어 원본 위에 덮어써지고, 식별자와 순서는 바뀌지 않으며, 화면 문구 파일의 키와 자리표시자가 언어 사이에서 일치한다. */
class MultiLanguageSampleTest {

    private static final ClasspathGameData DATA = new ClasspathGameData();
    private static final Path I18N = Path.of("src/main/resources/i18n");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-zA-Z][a-zA-Z0-9]*\\}");
    private static final Pattern HANGUL = Pattern.compile("[가-힣]");

    private static JsonNode core(GameData data, String id) {
        return data.coreLoreData().stream().filter(e -> id.equals(e.get("id").stringValue())).findFirst().orElseThrow();
    }

    /** [1] 한국어, 없는 값, 형식이 틀린 값은 한국어 원본 묶음을 그대로 돌려준다 */
    @Test
    void koreanAndInvalidCodesReturnTheOriginal() {
        assertThat(DATA.forLanguage("ko")).isSameAs(DATA);
        assertThat(DATA.forLanguage(null)).isSameAs(DATA);
        assertThat(DATA.forLanguage("../etc")).isSameAs(DATA);
        assertThat(DATA.forLanguage("KO")).isSameAs(DATA);
        assertThat(DATA.forLanguage("en")).isSameAs(DATA.forLanguage("EN"));
    }

    /** [2] 영어와 일본어 인물은 같은 id 와 같은 순서이고 설명은 그 언어로 읽힌다 */
    @Test
    void charactersKeepTheirIdentifiersInEveryLanguage() {
        List<String> ko = DATA.coreLoreData().stream().map(e -> e.get("id").stringValue()).toList();
        for (String lang : List.of("en", "ja")) {
            GameData data = DATA.forLanguage(lang);
            assertThat(data.coreLoreData().stream().map(e -> e.get("id").stringValue()).toList()).as(lang).isEqualTo(ko);
            assertThat(data.nameToIdMap().values()).as(lang).containsExactlyElementsOf(DATA.nameToIdMap().values());
        }
        assertThat(core(DATA.forLanguage("en"), "alex").get("name").stringValue()).isEqualTo("Alex");
        assertThat(core(DATA.forLanguage("en"), "alex").get("background").stringValue()).contains("Sample background");
        assertThat(core(DATA.forLanguage("ja"), "alex").get("background").stringValue()).contains("サンプルの背景");
        assertThat(core(DATA, "alex").get("background").stringValue()).contains("샘플 배경");   // 한국어 원본은 그대로
    }

    /** [3] 프리셋도 언어가 달라도 같은 순서와 개수다 */
    @Test
    void presetsKeepOrderAndCount() {
        JsonNode ko = DATA.presetCharacters();
        for (String lang : List.of("en", "ja")) {
            JsonNode other = DATA.forLanguage(lang).presetCharacters();
            assertThat(other.size()).as(lang).isEqualTo(ko.size());
            for (int i = 0; i < ko.size(); i++) assertThat(other.get(i).get("initialTier").asInt()).isEqualTo(ko.get(i).get("initialTier").asInt());
        }
    }

    /** [4] 화면 문구 파일: 영어, 일본어는 한국어의 모든 키를 가지고 자리표시자가 같으며, 한글이 섞이지 않는다 */
    @Test
    void uiTextFilesAreInSyncAcrossLanguages() throws IOException {
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.list(I18N.resolve("ko"))) {
            for (Path koFile : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                String name = koFile.getFileName().toString();
                JsonNode ko = MAPPER.readTree(Files.readString(koFile, StandardCharsets.UTF_8));
                for (String lang : List.of("en", "ja")) {
                    Path other = I18N.resolve(lang).resolve(name);
                    if (!Files.exists(other)) { problems.add(lang + "/" + name + " 파일 없음"); continue; }
                    JsonNode tr = MAPPER.readTree(Files.readString(other, StandardCharsets.UTF_8));
                    if (!keys(tr).containsAll(keys(ko))) problems.add(lang + "/" + name + " 에 한국어 키가 빠짐");   // 언어 전용 추가 키는 허용
                    ko.properties().forEach(e -> {
                        JsonNode v = tr.get(e.getKey());
                        if (v == null) return;
                        if (!placeholders(e.getValue().asString("")).equals(placeholders(v.asString("")))) problems.add(lang + "/" + name + " " + e.getKey() + " 자리표시자가 다름");
                        if (HANGUL.matcher(v.asString("")).find()) problems.add(lang + "/" + name + " " + e.getKey() + " 에 한글이 있음");
                    });
                }
            }
        }
        assertThat(problems).as("언어 사이 문구 파일 불일치").isEmpty();
    }

    private static TreeSet<String> keys(JsonNode node) {
        TreeSet<String> out = new TreeSet<>();
        node.properties().forEach(e -> out.add(e.getKey()));
        return out;
    }

    private static TreeSet<String> placeholders(String text) {
        TreeSet<String> out = new TreeSet<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) out.add(m.group());
        return out;
    }
}
