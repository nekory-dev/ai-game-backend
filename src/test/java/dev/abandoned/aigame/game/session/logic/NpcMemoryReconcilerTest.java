package dev.abandoned.aigame.game.session.logic;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.logic.NpcMemoryReconciler;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** NPC 기억 중복 정리: 같은 인물의 변형 키는 가장 최근에 갱신된 것 하나만 남는다. */
class NpcMemoryReconcilerTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** [1] npcMemory 와 갱신 시각을 가진 상태 생성 */
    private static GameState state(String memoryJson, String metaJson) {
        ObjectNode status = (ObjectNode) JSON.readTree("{\"npcMemory\":" + memoryJson + "}");
        GameState s = GameState.create((ObjectNode) JSON.readTree("{\"name\":\"Alex\"}"), (ArrayNode) JSON.readTree("[]"), status);
        if (metaJson != null) s.npcMemoryAt((ObjectNode) JSON.readTree(metaJson));
        return s;
    }

    private static JsonNode memory(GameState s) { return s.status().path("npcMemory"); }

    /** [2] 이번 턴에 바뀐 변형 키가 있으면 예전 키는 사라지고 새 문장이 남는다 */
    @Test
    void theEntryWrittenThisTurnWinsOverAnOlderVariant() {
        GameState s = state("{\"Rowan\":\"예전\",\"Rowan (Rowan)\":\"새 기억\"}", "{\"Rowan\":100}");
        JsonNode previous = JSON.readTree("{\"Rowan\":\"예전\"}");
        NpcMemoryReconciler.reconcile(s, previous, 5000);
        assertThat(memory(s).size()).isEqualTo(1);
        assertThat(memory(s).get("Rowan (Rowan)").stringValue()).isEqualTo("새 기억");
        assertThat(s.npcMemoryAt().get("Rowan (Rowan)").asLong()).isEqualTo(5000);
        assertThat(s.npcMemoryAt().has("Rowan")).isFalse();
    }

    /** [3] 바뀌지 않은 항목은 기존 시각을 유지해서, 오래된 쪽이 최신으로 둔갑하지 않는다 */
    @Test
    void anUnchangedEntryKeepsItsOldTimestampAndLosesToANewerVariant() {
        GameState s = state("{\"디저트 가게 주인\":\"오래된 쪽\",\"디저트가게주인\":\"최근 쪽\"}", "{\"디저트 가게 주인\":9000,\"디저트가게주인\":2000}");
        JsonNode previous = JSON.readTree("{\"디저트 가게 주인\":\"오래된 쪽\",\"디저트가게주인\":\"최근 쪽\"}");
        NpcMemoryReconciler.reconcile(s, previous, 10_000);
        assertThat(memory(s).size()).isEqualTo(1);
        assertThat(memory(s).get("디저트 가게 주인").stringValue()).as("뒤에 있어도 시각이 더 늦은 쪽").isEqualTo("오래된 쪽");
        assertThat(s.npcMemoryAt().get("디저트 가게 주인").asLong()).isEqualTo(9000);
    }

    /** [4] 시각이 같거나 기록이 없으면 맵에서 뒤에 있는 항목을 남긴다 */
    @Test
    void tiesAndUnknownTimestampsKeepTheLaterEntry() {
        GameState s = state("{\"반토르 경비병1\":\"앞\",\"반토르경비병1\":\"뒤\"}", null);
        JsonNode previous = JSON.readTree("{\"반토르 경비병1\":\"앞\",\"반토르경비병1\":\"뒤\"}");
        NpcMemoryReconciler.reconcile(s, previous, 10_000);
        assertThat(memory(s).size()).isEqualTo(1);
        assertThat(memory(s).get("반토르경비병1").stringValue()).isEqualTo("뒤");

        GameState both = state("{\"데스크 여직원\":\"가\",\"데스크여직원\":\"나\"}", null);
        NpcMemoryReconciler.reconcile(both, null, 7000);                    // 둘 다 이번 턴에 생긴 경우
        assertThat(memory(both).get("데스크여직원").stringValue()).isEqualTo("나");
    }

    /** [5] 다른 인물은 건드리지 않고, 새 항목은 이번 시각, 사라진 키의 시각은 지운다. 두 번 실행해도 결과가 같다 */
    @Test
    void differentPeopleAreUntouchedAndTheResultIsStable() {
        GameState s = state("{\"Rowan\":\"가\",\"Wren\":\"나\",\"Jules\":\"다\"}", "{\"Rowan\":1,\"Wren\":2,\"유령\":3}");
        JsonNode previous = JSON.readTree("{\"Rowan\":\"가\",\"Wren\":\"나\"}");
        NpcMemoryReconciler.reconcile(s, previous, 50);
        assertThat(List.copyOf(memory(s).propertyNames())).containsExactly("Rowan", "Wren", "Jules");
        assertThat(s.npcMemoryAt().get("Jules").asLong()).isEqualTo(50);
        assertThat(s.npcMemoryAt().has("유령")).isFalse();
        String once = memory(s).toString() + s.npcMemoryAt();
        NpcMemoryReconciler.reconcile(s, memory(s).deepCopy(), 99);
        assertThat(memory(s).toString() + s.npcMemoryAt()).isEqualTo(once);
    }

    /** [6] 기억이 없거나 객체가 아니면 아무것도 하지 않는다 */
    @Test
    void aMissingMemoryMapIsLeftAlone() {
        ObjectNode status = (ObjectNode) JSON.readTree("{\"vitality\":100}");
        GameState s = GameState.create((ObjectNode) JSON.readTree("{\"name\":\"Alex\"}"), (ArrayNode) JSON.readTree("[]"), status);
        NpcMemoryReconciler.reconcile(s, null, 1);
        assertThat(s.status().has("npcMemory")).isFalse();
    }

    /** [7] 이름 조회는 정확히 같은 키를 우선하고, 없으면 괄호와 띄어쓰기를 무시한다 */
    @Test
    void lookupPrefersTheExactKeyThenFallsBackToTheNormalizedName() {
        JsonNode memory = JSON.readTree("{\"Rowan\":\"A\",\"Rowan (Rowan)\":\"B\",\"데스크 여직원\":\"C\"}");
        assertThat(NpcMemoryReconciler.find(memory, "Rowan (Rowan)").stringValue()).isEqualTo("B");
        assertThat(NpcMemoryReconciler.find(memory, "Wren")).isNull();
        assertThat(NpcMemoryReconciler.find(JSON.readTree("{\"Wren\":\"D\"}"), "Wren (Wren)").stringValue()).isEqualTo("D");
        assertThat(NpcMemoryReconciler.find(memory, "데스크여직원").stringValue()).isEqualTo("C");
        assertThat(NpcMemoryReconciler.find(memory, null)).isNull();
    }
}
