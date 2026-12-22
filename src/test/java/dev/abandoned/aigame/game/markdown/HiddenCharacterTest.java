package dev.abandoned.aigame.game.markdown;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.PromptService;
import dev.abandoned.aigame.game.session.logic.CoreDataFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 미공개 인물(Quill): 파일은 읽히지만 어떤 목록, 프롬프트, 설정 파일에도 나오지 않는다 (만남 처리가 생기기 전까지). */
class HiddenCharacterTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final ClasspathGameData DATA = new ClasspathGameData();
    private static final Pattern QUILL = Pattern.compile("Quill|クイル|Quill|R2-M", Pattern.CASE_INSENSITIVE);

    /** [1] Quill 파일 칸: 19세, 티어 1, 외부 인물 형식의 필수 칸 */
    @Test
    void quillIsLoadedAsAHiddenCharacter() {
        assertThat(DATA.hiddenNpcData()).hasSize(1);
        ObjectNode quill = DATA.hiddenNpcData().get(0);
        assertThat(quill.path("id").asString()).isEqualTo("quill");
        assertThat(quill.path("age").asString()).startsWith("19");
        assertThat(quill.path("tier").asString()).isEqualTo("1");
        assertThat(quill.path("background").asString()).contains("샘플 배경").doesNotContain("Noa");
    }

    /** [2] 핵심, 외부, 프리셋 목록 어디에도 없다 */
    @Test
    void quillIsInNoRegularCharacterList() {
        for (var list : List.of(DATA.coreLoreData(), DATA.coreLoreTemplate(), DATA.extraNpcData())) {
            assertThat(list.stream().map(c -> c.path("id").asString())).doesNotContain("quill");
            assertThat(list.toString()).doesNotContainPattern(QUILL);
        }
        assertThat(DATA.presetCharacters().toString()).doesNotContainPattern(QUILL);
        assertThat(DATA.nameToIdMap().toString()).doesNotContainPattern(QUILL);
    }

    /** [3] Quill 파일, 인물 목록(index.md), 만난 뒤에만 쓰는 지시문 외의 설정 파일과 프롬프트 템플릿에 Quill 언급이 없다 */
    @Test
    void noOtherResourceMentionsQuill() throws Exception {
        try (Stream<Path> all = Files.walk(Path.of("src/main/resources"))) {
            for (Path p : all.filter(Files::isRegularFile).toList()) {
                String name = p.toString().replace('\\', '/');
                if (name.matches(".*game/[a-z]{2,8}/characters/(quill|index)\\.md")) continue;   // 언어별 파일(game/<언어>/)도 같은 규칙
                if (name.endsWith("/_sources.json")) continue;   // 영어 파일의 기준 해시 기록 (파일 이름만 있음)
                if (name.contains("/application") && name.endsWith(".yml")) continue;   // 서버 설정 (기능 플래그 이름), 클라이언트와 모델에 전달되지 않음
                if (name.matches(".*game/[a-z]{2,8}/gallery\\.json")) continue;   // 갤러리 설정: 만나기 전에는 서버가 항목을 내려주지 않음 (QuillHiddenApiTest 가 응답으로 확인)
                if (name.matches(".*prompts/[a-z]{2,8}/dynamic/quill-encountered\\.txt")) continue;   // 만난 뒤에만 쓰이는 지시문
                if (!List.of(".md", ".json", ".txt", ".yml", ".yaml", ".properties", ".sql", ".html").stream().anyMatch(name::endsWith)) continue;   // 텍스트 파일만 검사
                assertThat(Files.readString(p)).as(name + " 에 Quill 언급이 있으면 만나기 전에 노출될 수 있어요").doesNotContainPattern(QUILL);
            }
        }
    }

    /** [4] 정적, 동적 프롬프트에 Quill가 없다 (이름 공개, Echo 만남 등 모든 마일스톤 조합과 이스터에그 모드에서) */
    @Test
    void promptsNeverMentionQuill() throws Exception {
        var prompts = new PromptService(DATA);
        JsonNode profile = MAPPER.readTree("{\"name\":\"Alex\",\"age\":\"22\",\"gender\":\"남성\",\"tier\":\"45 (용병)\",\"cyberware\":\"군용\",\"background\":\"배경\",\"initialTier\":45}");
        JsonNode core = CoreDataFactory.generate(DATA, "Alex", "22");
        JsonNode status = MAPPER.readTree("{\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[]}");
        JsonNode rels = MAPPER.readTree("[]");
        for (List<String> seen : List.<List<String>>of(List.of(), List.of("NOA_NAME_REVEALED"), List.of("NOA_NAME_REVEALED", "ECHO_ENCOUNTERED", "ECHO_REVEALED", "ROWAN_LOVER_DECEASED"))) {
            for (boolean egg : new boolean[] {false, true}) {
                assertThat(prompts.staticNarrativePrompt(profile, egg, false, seen)).doesNotContainPattern(QUILL);
                assertThat(prompts.staticNarrativePrompt(profile, false, egg, seen)).doesNotContainPattern(QUILL);
                assertThat(prompts.dynamicNarrativePrompt(profile, core, rels, MAPPER.readTree("{}"), status, egg, false, seen)).doesNotContainPattern(QUILL);
                assertThat(prompts.statusSystemPrompt(profile, egg, false, seen)).doesNotContainPattern(QUILL);
            }
        }
    }

    /** [4-1] 영어 정적, 동적 프롬프트에도 Quill가 없다 (영어 설정 데이터와 영어 프롬프트로) */
    @Test
    void englishPromptsNeverMentionQuill() throws Exception {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use("en")) {
            var prompts = new PromptService(DATA);
            JsonNode profile = MAPPER.readTree("{\"name\":\"Alex\",\"age\":\"22\",\"gender\":\"남성\",\"tier\":\"45 (용병)\",\"cyberware\":\"군용\",\"background\":\"배경\",\"initialTier\":45}");
            JsonNode core = CoreDataFactory.generate(DATA.forLanguage("en"), "Alex", "22");
            JsonNode status = MAPPER.readTree("{\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[]}");
            JsonNode rels = MAPPER.readTree("[]");
            for (List<String> seen : List.<List<String>>of(List.of(), List.of("NOA_NAME_REVEALED"), List.of("NOA_NAME_REVEALED", "ECHO_ENCOUNTERED", "ECHO_REVEALED", "ROWAN_LOVER_DECEASED"))) {
                for (boolean egg : new boolean[] {false, true}) {
                    assertThat(prompts.staticNarrativePrompt(profile, egg, false, seen)).doesNotContainPattern(QUILL);
                    assertThat(prompts.staticNarrativePrompt(profile, false, egg, seen)).doesNotContainPattern(QUILL);
                    assertThat(prompts.dynamicNarrativePrompt(profile, core, rels, MAPPER.readTree("{}"), status, egg, false, seen)).doesNotContainPattern(QUILL);
                    assertThat(prompts.statusSystemPrompt(profile, egg, false, seen)).doesNotContainPattern(QUILL);
                }
            }
        }
    }

    /** [4-2] 일본어 정적, 동적 프롬프트에도 Quill가 없다 (일본어 설정 데이터와 일본어 프롬프트로) */
    @Test
    void japanesePromptsNeverMentionQuill() throws Exception {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use("ja")) {
            var prompts = new PromptService(DATA);
            JsonNode profile = MAPPER.readTree("{\"name\":\"アレックス\",\"age\":\"22\",\"gender\":\"남성\",\"tier\":\"45 (용병)\",\"cyberware\":\"군용\",\"background\":\"배경\",\"initialTier\":45}");
            JsonNode core = CoreDataFactory.generate(DATA.forLanguage("ja"), "アレックス", "22");
            JsonNode status = MAPPER.readTree("{\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[]}");
            JsonNode rels = MAPPER.readTree("[]");
            for (List<String> seen : List.<List<String>>of(List.of(), List.of("NOA_NAME_REVEALED"), List.of("NOA_NAME_REVEALED", "ECHO_ENCOUNTERED", "ECHO_REVEALED", "ROWAN_LOVER_DECEASED"))) {
                for (boolean egg : new boolean[] {false, true}) {
                    assertThat(prompts.staticNarrativePrompt(profile, egg, false, seen)).doesNotContainPattern(QUILL);
                    assertThat(prompts.staticNarrativePrompt(profile, false, egg, seen)).doesNotContainPattern(QUILL);
                    assertThat(prompts.dynamicNarrativePrompt(profile, core, rels, MAPPER.readTree("{}"), status, egg, false, seen)).doesNotContainPattern(QUILL);
                    assertThat(prompts.statusSystemPrompt(profile, egg, false, seen)).doesNotContainPattern(QUILL);
                }
            }
        }
    }
}
