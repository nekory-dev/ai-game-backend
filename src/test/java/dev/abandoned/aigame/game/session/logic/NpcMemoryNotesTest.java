package dev.abandoned.aigame.game.session.logic;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.session.logic.NpcMemoryNotes;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서사에 싣을 NPC 기억 선택 규칙: 직전 장면, 입력 언급, 호감도 300 초과 (사망, 플레이어, 미공개 인물 제외). */
class NpcMemoryNotesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** [1] 상태 JSON 생성 (memory 는 이름: 기억, scene 은 직전 장면 이름 목록, rel 은 이름:호감도) */
    private static JsonNode status(String memory, String scene, String rel, String all) {
        return JSON.readTree("{\"npcMemory\":{" + memory + "},\"npcs\":[" + scene + "],\"relationships\":[" + rel + "],\"allEncounteredNPCs\":[" + all + "]}");
    }

    private static String npc(String name) { return "{\"name\":\"" + name + "\",\"status\":\"활동 중\"}"; }
    private static String rel(String name, int affinity) { return "{\"targetName\":\"" + name + "\",\"affinity\":" + affinity + "}"; }

    private static List<String> names(List<NpcMemoryNotes.Note> notes) { return notes.stream().map(NpcMemoryNotes.Note::name).toList(); }

    /** [2] 직전 장면의 NPC는 괄호 표기가 달라도 선택된다 */
    @Test
    void sceneNpcsAreSelectedEvenWithDifferentNameForms() {
        JsonNode st = status("\"Rowan\":\"가\",\"Wren\":\"나\",\"바텐더\":\"다\"", npc("Alex") + "," + npc("Rowan (Rowan)") + "," + npc("Wren (Wren)"), "", "");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), "안녕"))).containsExactly("Rowan", "Wren");
    }

    /** [3] 입력에서 이름이 언급된 NPC가 선택되고, 띄어쓰기 변형과 조사가 붙어도 인식한다 */
    @Test
    void mentionedNpcsAreSelected() {
        JsonNode st = status("\"Jules\":\"가\",\"디저트 가게 주인\":\"나\",\"바텐더\":\"다\"", npc("Alex"), "", "");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), "Jules에게 말을 건다"))).containsExactly("Jules");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), "디저트가게주인에게 간다"))).containsExactly("디저트 가게 주인");
    }

    /** [4] 한 글자 이름은 입력 언급으로 판정하지 않는다 (일반 단어와 겹침) */
    @Test
    void singleCharacterNamesAreNotMatchedByMention() {
        JsonNode st = status("\"장\":\"가\",\"린\":\"나\"", npc("Alex"), "", "");
        assertThat(NpcMemoryNotes.select(st, "Alex", List.of(), "장면이 바뀌고 린이 보인다 장")).isEmpty();
        JsonNode inScene = status("\"장\":\"가\"", npc("장"), "", "");
        assertThat(names(NpcMemoryNotes.select(inScene, "Alex", List.of(), ""))).as("장면에 있으면 포함").containsExactly("장");
    }

    /** [5] 호감도 절댓값 300 초과만 선택 (300 은 제외, 음수도 포함) */
    @Test
    void highAffinityNpcsAreSelectedOnlyAboveTheThreshold() {
        JsonNode st = status("\"Rowan\":\"가\",\"Dana\":\"나\",\"Jules\":\"다\",\"켄지\":\"라\"", npc("Alex"),
                rel("Rowan", 301) + "," + rel("Dana", 300) + "," + rel("Jules", -450) + "," + rel("켄지", 10), "");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), ""))).containsExactly("Rowan", "Jules");
    }

    /** [6] 사망한 인물은 장면, 언급, 호감도 어느 기준에도 제외된다 */
    @Test
    void deadNpcsAreExcludedByEveryRule() {
        String dead = "{\"name\":\"Victor\",\"status\":\"사망 (처형됨)\"}";
        JsonNode st = status("\"Victor\":\"가\",\"마에다\":\"나\",\"Wren\":\"다\"", npc("Wren") + "," + dead,
                rel("Victor", 500), dead + ",{\"name\":\"마에다\",\"status\":\"Dead\"}");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), "Victor와 마에다를 떠올린다"))).containsExactly("Wren");
    }

    /** [7] 플레이어 본인의 기억은 싣지 않는다 */
    @Test
    void thePlayerOwnMemoryIsExcluded() {
        JsonNode st = status("\"Alex\":\"가\",\"Wren\":\"나\"", npc("Alex") + "," + npc("Wren"), "", "");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), ""))).containsExactly("Wren");
    }

    /** [8] Noa와 Echo는 공개되기 전에는 장면에 있어도 싣지 않고, 공개 후에는 싣는다 */
    @Test
    void hiddenCharactersAreHeldBackUntilRevealed() {
        JsonNode st = status("\"Noa\":\"가\",\"Echo\":\"나\",\"Rowan\":\"다\"", npc("Noa") + "," + npc("Echo") + "," + npc("Rowan"), "", "");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of(), ""))).containsExactly("Rowan");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of("NOA_NAME_REVEALED"), ""))).containsExactly("Noa", "Rowan");
        assertThat(names(NpcMemoryNotes.select(st, "Alex", List.of("NOA_NAME_REVEALED", "ECHO_REVEALED"), ""))).containsExactly("Noa", "Echo", "Rowan");
    }

    /** [9] 순위는 장면, 언급, 호감도 순이고 중복 없이 최대 8명, 긴 기억은 잘린다 */
    @Test
    void ordersByRankCapsTheCountAndTruncatesLongMemories() {
        StringBuilder mem = new StringBuilder();
        StringBuilder scene = new StringBuilder(npc("Alex"));
        for (int i = 1; i <= 10; i++) {
            mem.append(mem.isEmpty() ? "" : ",").append("\"인물").append(i).append("\":\"").append(i == 1 ? "가".repeat(900) : "기억").append("\"");
            scene.append(",").append(npc("인물" + i));
        }
        JsonNode many = status(mem.toString(), scene.toString(), "", "");
        List<NpcMemoryNotes.Note> notes = NpcMemoryNotes.select(many, "Alex", List.of(), "");
        assertThat(notes).hasSize(NpcMemoryNotes.MAX_NOTES);
        assertThat(notes.get(0).memory()).hasSize(NpcMemoryNotes.MAX_ENTRY_CHARS + 1).endsWith("…");

        JsonNode mixed = status("\"호감인물\":\"가\",\"언급인물\":\"나\",\"장면인물\":\"다\"", npc("장면인물"), rel("호감인물", 400), "");
        assertThat(names(NpcMemoryNotes.select(mixed, "Alex", List.of(), "언급인물을 부른다"))).containsExactly("장면인물", "언급인물", "호감인물");
    }

    /** [10] 기억이 없거나 비어 있으면 아무것도 싣지 않는다 */
    @Test
    void noMemoryMeansNothingToInject() {
        assertThat(NpcMemoryNotes.select(JSON.readTree("{\"npcs\":[]}"), "Alex", List.of(), "입력")).isEmpty();
        assertThat(NpcMemoryNotes.select(status("\"Wren\":\"  \"", npc("Wren"), "", ""), "Alex", List.of(), "")).isEmpty();
    }

    /** [11] 같은 인물의 변형 키가 남아 있어도 한 번만 싣는다 */
    @Test
    void variantKeysOfTheSameNpcAreInjectedOnce() {
        JsonNode st = status("\"디저트 가게 주인\":\"앞\",\"디저트가게주인\":\"뒤\"", npc("디저트 가게 주인"), "", "");
        assertThat(NpcMemoryNotes.select(st, "Alex", List.of(), "")).hasSize(1);
    }
}
