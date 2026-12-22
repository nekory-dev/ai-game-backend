package dev.abandoned.aigame.game;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.support.OriginalData;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * 고정 규칙(주인공 절대 규칙, 호감도 연기 규칙표)을 캐시되는 정적 지침으로 옮긴 구성의 검증.
 * 원본 구성(골든 테스트 기준)과 문구가 같고 위치만 달라야 하며, 옮긴 문구는 캐시 키에 포함된 값(이름)에만 의존해야 한다.
 */
class PromptFixedRulesTest {

    private static final GameData DATA = OriginalData.create();
    private static final PromptService LEGACY = new PromptService(DATA);
    private static final PromptService MOVED = new PromptService(DATA, true);
    private static final JsonMapper M = JsonMapper.builder().build();
    private static final String NEW_HEADER = "### 🚨 PROTAGONIST ROLEPLAY RULES (CRITICAL) 🚨 ###";

    private static Set<String> lines(String text) {
        Set<String> out = new LinkedHashSet<>();
        Arrays.stream(text.split("\n")).map(String::strip).filter(l -> !l.isEmpty()).forEach(out::add);
        return out;
    }

    private static JsonNode profile(String name) {
        return M.readTree("{\"name\":\"" + name + "\",\"age\":\"22\",\"gender\":\"남성\",\"background\":\"테스트 배경\"}");
    }

    private static JsonNode status() {
        return M.readTree("{\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"cyberware\":\"C.P.\","
                + "\"relationships\":[{\"targetId\":\"rowan\",\"targetName\":\"Rowan\",\"affinity\":200}],\"narrativeLog\":[\"사건 하나\"],\"compressedMemories\":[]}");
    }

    private String dynamic(PromptService prompts, String name, boolean easter, boolean rowan, List<String> seen) {
        ArrayNode core = M.createArrayNode();
        DATA.coreLoreData().forEach(core::add);
        JsonNode status = status();
        return prompts.dynamicNarrativePrompt(profile(name), core, status.get("relationships"), M.createObjectNode(), status, easter, rowan, seen);
    }

    /** [1] 옮긴 문구는 정적 지침 끝에 그대로 붙고, 동적 프롬프트에서는 빠진다. 합치면 원본과 같은 줄 집합이다 */
    @Test
    void theSameLinesAreJustInAnotherPlace() {
        for (String name : List.of("Alex", "플레이어")) {
            for (boolean[] mode : new boolean[][] {{false, false}, {true, false}, {false, true}}) {
                for (List<String> seen : List.of(List.<String>of(), List.of("ECHO_ENCOUNTERED"), List.of("NOA_NAME_REVEALED", "ROWAN_LOVER_DECEASED", "ECHO_REVEALED"))) {
                    String label = name + "/" + Arrays.toString(mode) + "/" + seen;
                    String legacyStatic = LEGACY.staticNarrativePrompt(profile(name), mode[0], mode[1], seen);
                    String movedStatic = MOVED.staticNarrativePrompt(profile(name), mode[0], mode[1], seen);
                    assertThat(movedStatic).as(label).startsWith(legacyStatic);                 // 기존 정적 지침은 그대로, 끝에 덧붙임
                    String tail = movedStatic.substring(legacyStatic.length());

                    Set<String> legacyDynamic = lines(dynamic(LEGACY, name, mode[0], mode[1], seen));
                    Set<String> movedDynamic = lines(dynamic(MOVED, name, mode[0], mode[1], seen));
                    Set<String> movedAll = new LinkedHashSet<>(movedDynamic);
                    movedAll.addAll(lines(tail));

                    assertThat(movedAll).as(label + " 원본의 모든 줄이 남아 있다").containsAll(legacyDynamic);
                    Set<String> extra = new LinkedHashSet<>(movedAll);
                    extra.removeAll(legacyDynamic);
                    assertThat(extra).as(label + " 새로 생긴 줄은 머리말뿐").containsExactly(NEW_HEADER);
                }
            }
        }
    }

    /** [2] 규칙표와 절대 규칙은 동적 프롬프트에서 빠지고 정적 지침에만 있으며, 동적 프롬프트는 짧아진다 */
    @Test
    void theFixedRulesLeaveTheDynamicPrompt() {
        String legacyDynamic = dynamic(LEGACY, "Alex", false, false, List.of());
        String movedDynamic = dynamic(MOVED, "Alex", false, false, List.of());
        String movedStatic = MOVED.staticNarrativePrompt(profile("Alex"), false, false, List.of());

        assertThat(legacyDynamic).contains("AFFINITY ROLEPLAY LOGIC").contains("[ 절대 규칙 ]");
        assertThat(movedDynamic).doesNotContain("AFFINITY ROLEPLAY LOGIC").doesNotContain("[ 절대 규칙 ]").doesNotContain("[ 추론 지침 ]");
        assertThat(movedStatic).contains("AFFINITY ROLEPLAY LOGIC").contains("[ 절대 규칙 ]").contains("[ 추론 지침 ]");
        assertThat(legacyDynamic.length() - movedDynamic.length()).isGreaterThan(1500);
        // 턴마다 바뀌는 부분(주인공 배경, 캐릭터 시트, 로그, 현재 상태)은 동적 프롬프트에 남는다
        assertThat(movedDynamic).contains("테스트 배경").contains("DYNAMIC CHARACTER UPDATES").contains("사건 하나").contains("CURRENT IN-GAME STATUS");
    }

    /** [3] 옮긴 문구는 이름만 치환하며(이름은 캐시 키에 있음) 이름별로 다르고 치환되지 않은 토큰이 없다 */
    @Test
    void theMovedTextDependsOnlyOnTheName() {
        String alex = MOVED.staticNarrativePrompt(profile("Alex"), false, false, List.of());
        String other = MOVED.staticNarrativePrompt(profile("민수"), false, false, List.of());
        assertThat(alex).doesNotContain("${");
        assertThat(other).doesNotContain("${").contains("플레이어(\"민수\")");
        assertThat(alex).isNotEqualTo(other);
        // 같은 입력이면 항상 같은 결과 (캐시 키가 같은 사용자들이 같은 지침을 공유)
        assertThat(MOVED.staticNarrativePrompt(profile("Alex"), false, false, List.of())).isEqualTo(alex);
        // 주인공 배경(캐시 키에 없는 값)은 정적 지침에 들어가지 않는다
        assertThat(alex).doesNotContain("테스트 배경");
    }
}
