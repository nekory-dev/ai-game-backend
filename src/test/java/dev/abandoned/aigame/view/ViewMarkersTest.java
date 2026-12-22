package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.GameData;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 숨김 캐릭터 중립 표식(hiddenChar) 검증: 클라이언트가 이름 대신 이 표식으로 Noa를 식별하며, 표식이 이름을 노출하지 않아야 함. */
class ViewMarkersTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final GameData DATA = new ClasspathGameData();
    private static final String PHRASE = "Noa의 천생연분";

    /** [1] Noa 호감도, 플레이어 이름, Rowan 이스터에그 여부로 GateState 생성 */
    private static GateState state(double noa, String player, boolean rowanEgg) {
        return new GateState(player, Map.of("noa", noa), Set.of(), rowanEgg, false, "salt");
    }

    /** [2] Noa와 Rowan가 npcs, 관계에 있고 코어 데이터를 포함한 상태 생성 */
    private static ObjectNode status() {
        ObjectNode status = (ObjectNode) MAPPER.readTree("""
                {"npcs":[{"id":"noa","name":"Noa","age":"20","gender":"여성","tier":"70","specialty":"x","status":"정상","action":"-"},
                         {"id":"rowan","name":"Rowan","age":"22","gender":"여성","tier":"45","specialty":"x","status":"정상","action":"-"}],
                 "allEncounteredNPCs":[{"id":"noa","name":"Noa","age":"20","gender":"여성","tier":"70","specialty":"x","status":"정상","action":"-"}],
                 "relationships":[{"targetId":"noa","targetName":"Noa","affinity":10},{"targetId":"rowan","targetName":"Rowan","affinity":10}]}""");
        ArrayNode core = status.putArray("liveCoreData");
        DATA.coreLoreData().forEach(e -> core.add(e.deepCopy()));
        return status;
    }

    /**
     * [3] Noa 객체(id, targetId 가 noa 또는 npc_ 로 시작)에만 hiddenChar 가 붙었는지 검증
     *
     * @return 표식이 붙은 Noa 객체 수
     */
    private static int marked(JsonNode list) {
        int n = 0;
        for (JsonNode e : list) {
            boolean noa = "noa".equals(e.path("id").asString("")) || "noa".equals(e.path("targetId").asString(""))
                    || e.path("id").asString("").startsWith("npc_") || e.path("targetId").asString("").startsWith("npc_");
            assertThat(e.path("hiddenChar").asBoolean(false)).as(e.toString()).isEqualTo(noa);
            if (noa) n++;
        }
        return n;
    }

    /** [4] 모든 공개 단계에서 Noa의 객체마다 표식이 정확히 1개씩 붙음 */
    @Test
    void everyObjectOfNoaIsMarkedAtEveryStage() {
        for (double noa : new double[]{0, 150, 300, 500, 700, 900, 1000}) {
            ObjectNode view = ClientViewAssembler.status(status(), state(noa, "Alex", false));
            assertThat(marked(view.get("npcs"))).as("npcs @" + noa).isEqualTo(1);
            assertThat(marked(view.get("allEncounteredNPCs"))).isEqualTo(1);
            assertThat(marked(view.get("relationships"))).isEqualTo(1);
            assertThat(marked(view.get("liveCoreData"))).isEqualTo(1);
            assertThat(marked(ClientViewAssembler.coreData(status().get("liveCoreData"), state(noa, "Alex", false)))).isEqualTo(1);
        }
    }

    /** [5] 잠긴 Noa의 표식이 이름을 노출하지 않음 */
    @Test
    void theMarkerOnALockedNoaDoesNotLeakHerName() {
        ObjectNode view = ClientViewAssembler.status(status(), state(0, "Alex", false));
        LeakScanner.assertNoLeak(view, LeakScanner.forbiddenForNoa(DATA).stream().filter(f -> !f.equals("\"noa\"")).toList());
    }

    /**
     * [6] 코어 데이터에서 Alex 항목의 relation 값 조회
     *
     * @throws AssertionError Alex 항목이 없을 때 발생
     */
    private static String alexRelation(ArrayNode core) {
        for (JsonNode e : core) if ("alex".equals(e.path("id").asString(""))) return e.path("relation").stringValue();
        throw new AssertionError("no alex");
    }

    /** [7] Alex의 Noa 관계 문구는 완전히 공개되기 전까지 {{NOA_RELATION}} 토큰 하나로 대체 */
    @Test
    void leadRelationToNoaIsOneTokenUntilSheIsFullyKnown() {
        ArrayNode real = status().withArray("liveCoreData");
        assertThat(alexRelation(real)).contains(PHRASE);
        for (double noa : new double[]{0, 150, 500, 999}) {
            String rel = alexRelation(ClientViewAssembler.coreData(real, state(noa, "Alex", false)));
            assertThat(rel).as("@" + noa).contains("{{NOA_RELATION}}").doesNotContain("Noa").doesNotContain("{{NOA_NAME}}");
            assertThat(rel).isEqualTo("Rowan의 소꿉친구, Wren의 동료, Jules의 친구, {{NOA_RELATION}}");
        }
        assertThat(alexRelation(ClientViewAssembler.coreData(real, state(1000, "Alex", false)))).contains(PHRASE).doesNotContain("{{");
        // Rowan 이스터에그는 다시 잠그고, Noa 본인 플레이어는 모두 알고 있음
        assertThat(alexRelation(ClientViewAssembler.coreData(real, state(1000, "Alex", true)))).contains("{{NOA_RELATION}}");
        assertThat(alexRelation(ClientViewAssembler.coreData(real, state(0, "Noa", false)))).contains(PHRASE);
        // 상태에 포함된 코어 데이터도 동일
        ObjectNode view = ClientViewAssembler.status(status(), state(0, "Alex", false));
        assertThat(alexRelation((ArrayNode) view.get("liveCoreData"))).contains("{{NOA_RELATION}}");
        assertThat(view.toString()).doesNotContain("{{NOA_NAME}}{{NOA_NAME}}").doesNotContain(PHRASE);
    }

    /** [8] {{NOA_RELATION}} 토큰은 TextRedactor 가 다시 가공하지 않음 */
    @Test
    void theTokenIsNotProcessedAgainByTheTextRedactor() {
        assertThat(TextRedactor.redact("관계: {{NOA_RELATION}}", state(0, "Alex", false))).isEqualTo("관계: {{NOA_RELATION}}");
        assertThat(TextRedactor.redact("{{NOA_RELATION}} 70", state(0, "Alex", false))).startsWith("{{NOA_RELATION}}");
    }
}
