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

/** ClientViewAssembler 검증: 호감도, 마일스톤, 이스터에그 상태에 따른 Noa/Echo 정보 가림과 단계별 공개. */
class ClientViewAssemblerTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final GameData DATA = new ClasspathGameData();
    private static final List<String> FORBIDDEN = LeakScanner.forbiddenForNoa(DATA);

    /**
     * [1] 호감도(noa), 플레이어 이름, Rowan 이스터에그, 마일스톤으로 GateState 생성
     *
     * Echo 호감도는 0, 세션 솔트는 session-salt 고정.
     */
    private static GateState state(double noa, String player, boolean rowanEgg, String... milestones) {
        return new GateState(player, Map.of("noa", noa, "echo", 0.0), Set.of(milestones), rowanEgg, false, "session-salt");
    }

    /** [2] Noa와 Echo가 실제 상태처럼 모든 필드(npcs, 관계, 기억, 로그, 코어 데이터 등)에 등장하는 원본 상태 생성 */
    private static ObjectNode realStatus() {
        ObjectNode status = (ObjectNode) MAPPER.readTree("""
                {"tier":15,"vitality":100,"survivalChance":90,"injuries":"Noa의 칼에 베인 상처","threatLevel":"낮음",
                 "npcs":[
                   {"id":"noa","name":"Noa","age":"20세","gender":"여성","tier":"70 (최상위 해커)","specialty":"해커","status":"정상","action":"Noa가 지켜본다"},
                   {"id":"rowan","name":"Rowan","age":"22세","gender":"여성","tier":"45","specialty":"로커","status":"정상","action":"웃는다"},
                   {"id":"echo","name":"Echo","age":"19세","gender":"여성","tier":"60","specialty":"암살자","status":"정상","action":"숨어 있다"}],
                 "allEncounteredNPCs":[{"id":"noa","name":"Noa (Noa)","age":"20세","gender":"여성","tier":"70","specialty":"해커","status":"정상","action":"-"}],
                 "relationships":[
                   {"targetId":"noa","targetName":"Noa","affinity":120},
                   {"targetId":"rowan","targetName":"Rowan","affinity":50},
                   {"targetId":"echo","targetName":"Echo","affinity":10}],
                 "npcMemory":{"Noa":"Noa는 Alex을 기억한다","Rowan":"Rowan는 웃었다","Echo":"Echo는 숨었다"},
                 "narrativeLog":["Noa가 나타났다. 티어 70","평범한 로그"],
                 "pendingNarrativeInjection":"[ SYSTEM ] N0-A 신호 감지"}""");
        ArrayNode core = status.putArray("liveCoreData");
        DATA.coreLoreData().forEach(e -> core.add(e.deepCopy()));
        return status;
    }

    /** [3] id 또는 targetId 가 일치하는 첫 요소 반환 (없으면 null) */
    private static JsonNode byId(JsonNode list, String id) {
        for (JsonNode e : list) if (id.equals(e.path("id").asString()) || id.equals(e.path("targetId").asString())) return e;
        return null;
    }

    /** [4] 잠긴 Noa는 상태 어디에도 이름, 티어 등 실정보를 남기지 않고 코드네임 N0-A 와 자리표시자만 노출 */
    @Test
    void aLockedNoaLeavesNothingBehindAnywhereInTheStatus() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(120, "Alex", false));
        LeakScanner.assertNoLeak(view, FORBIDDEN);

        JsonNode npc = view.get("npcs").get(0);
        assertThat(npc.get("name").stringValue()).isEqualTo("N0-A");          // 코드네임은 항상 노출
        assertThat(npc.get("id").stringValue()).isEqualTo(OpaqueIds.of("session-salt", "noa"));
        assertThat(npc.get("locked").booleanValue()).isTrue();
        assertThat(npc.get("hiddenChar").booleanValue()).isTrue();
        assertThat(npc.get("tier").stringValue()).isEqualTo("???");
        assertThat(npc.get("action").stringValue()).isEqualTo("{{NOA_NAME}}가 지켜본다");

        JsonNode rel = view.get("relationships").get(0);
        assertThat(rel.get("targetName").stringValue()).isEqualTo("N0-A");
        assertThat(rel.get("affinity").asInt()).isZero();
        assertThat(byId(view.get("allEncounteredNPCs"), OpaqueIds.of("session-salt", "noa")).get("name").stringValue()).isEqualTo("N0-A");
        JsonNode core = byId(view.get("liveCoreData"), OpaqueIds.of("session-salt", "noa"));
        assertThat(core.get("name").stringValue()).isEqualTo("N0-A");
        for (String hidden : List.of("title", "age", "gender", "tier", "job", "origin", "background", "personality", "appearance", "relation", "gear")) {
            assertThat(core.get(hidden).stringValue()).as(hidden).isEqualTo("???");     // 코드네임 외 전부 잠김 유지
        }

        assertThat(view.get("narrativeLog").get(0).stringValue()).isEqualTo("{{NOA_NAME}}가 나타났다. 티어 {{NOA_TIER}}");
        assertThat(view.get("injuries").stringValue()).isEqualTo("{{NOA_NAME}}의 칼에 베인 상처");
        assertThat(view.get("npcMemory").has("N0-A")).isTrue();
        assertThat(view.get("npcMemory").has("Noa")).isFalse();
    }

    /** [5] Rowan 이스터에그 중에는 코드네임 없이 ??? 로 가리고 기존 마스킹 방식 유지 */
    @Test
    void duringTheRowanEggTheMaskingStaysAsItWas() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(900, "Alex", true));
        LeakScanner.assertNoLeak(view, FORBIDDEN);
        assertThat(view.toString()).doesNotContain("N0-A");
        assertThat(view.get("npcs").get(0).get("name").stringValue()).isEqualTo("???");
        assertThat(view.get("relationships").get(0).get("targetName").stringValue()).isEqualTo("???");
        assertThat(byId(view.get("liveCoreData"), OpaqueIds.of("session-salt", "noa")).get("name").stringValue()).isEqualTo("???");
        assertThat(view.get("npcMemory").has(OpaqueIds.of("session-salt", "noa"))).isTrue();
        assertThat(view.get("npcs").get(0).get("hiddenChar").booleanValue()).isTrue();
    }

    /** [6] 이름이 공개되면 코드네임 대신 실제 이름 노출 */
    @Test
    void theCodenameIsGoneOnceTheNameIsKnown() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(150, "Alex", false));
        assertThat(view.get("npcs").get(0).get("name").stringValue()).isEqualTo("Noa");
        assertThat(view.get("relationships").get(0).get("targetName").stringValue()).isEqualTo("Noa");
        assertThat(byId(view.get("liveCoreData"), "noa").get("name").stringValue()).isEqualTo("Noa");
        assertThat(view.get("npcMemory").has("Noa")).isTrue();
    }

    /** [7] 가림 처리가 원본 상태 객체를 수정하지 않음 */
    @Test
    void theRealStatusIsNeverModified() {
        ObjectNode real = realStatus();
        String before = real.toString();
        ClientViewAssembler.status(real, state(0, "Alex", false));
        assertThat(real.toString()).isEqualTo(before);
    }

    /** [8] 공개 캐릭터(Rowan)와 일반 필드는 변경 없음 */
    @Test
    void publicCharactersAreUntouched() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(0, "Alex", false));
        assertThat(byId(view.get("npcs"), "rowan").get("name").stringValue()).isEqualTo("Rowan");
        assertThat(byId(view.get("relationships"), "rowan").get("affinity").asInt()).isEqualTo(50);
        assertThat(view.get("npcMemory").get("Rowan").stringValue()).isEqualTo("Rowan는 웃었다");
        assertThat(view.get("narrativeLog").get(1).stringValue()).isEqualTo("평범한 로그");
        assertThat(view.get("vitality").asInt()).isEqualTo(100);
    }

    /** [9] 이름은 능력치보다 먼저 공개 (티어는 ??? 와 자리표시자 유지) */
    @Test
    void theNameOpensBeforeTheStats() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(150, "Alex", false));
        JsonNode npc = view.get("npcs").get(0);
        assertThat(npc.get("name").stringValue()).isEqualTo("Noa");
        assertThat(npc.get("id").stringValue()).isEqualTo("noa");
        assertThat(npc.get("tier").stringValue()).isEqualTo("???");
        assertThat(view.get("narrativeLog").get(0).stringValue()).isEqualTo("Noa가 나타났다. 티어 {{NOA_TIER}}");
    }

    /** [10] 완전 공개 시 Noa의 npcs, 관계, 코어 데이터, 로그가 실제 값과 동일 (hiddenChar 표식 제외) */
    @Test
    void everythingAboutNoaIsRealOnceItIsFullyUnlocked() {
        ObjectNode real = realStatus();
        ObjectNode view = ClientViewAssembler.status(real, state(1000, "Alex", false));
        // 완전 공개: 실제 값 그대로, 숨김 캐릭터 객체임을 알리는 중립 표식(hiddenChar)만 추가
        ObjectNode npc = (ObjectNode) byId(view.get("npcs"), "noa").deepCopy();
        assertThat(npc.remove("hiddenChar").booleanValue()).isTrue();
        assertThat(npc.remove("dead").booleanValue()).isFalse();   // 서버가 판정해 추가한 사망 여부
        assertThat(npc.toString()).isEqualTo(byId(real.get("npcs"), "noa").toString());
        assertThat(byId(view.get("relationships"), "noa").get("affinity").asInt()).isEqualTo(120);
        assertThat(byId(view.get("relationships"), "noa").get("hiddenChar").booleanValue()).isTrue();
        ObjectNode core = (ObjectNode) byId(view.get("liveCoreData"), "noa").deepCopy();
        assertThat(core.remove("hiddenChar").booleanValue()).isTrue();
        core.remove("dead");
        assertThat(core.toString()).isEqualTo(byId(real.get("liveCoreData"), "noa").toString());
        assertThat(view.get("narrativeLog").get(0).stringValue()).isEqualTo("Noa가 나타났다. 티어 70");
    }

    /** [11] 코어 데이터 항목은 호감도 구간에 따라 필드별로 순차 공개 */
    @Test
    void theCoreEntryOpensFieldByField() {
        JsonNode real = byId(realStatus().get("liveCoreData"), "noa");
        JsonNode at500 = byId(ClientViewAssembler.status(realStatus(), state(500, "Alex", false)).get("liveCoreData"), "noa");
        assertThat(at500.get("name").stringValue()).isEqualTo(real.get("name").stringValue());
        assertThat(at500.get("tier").stringValue()).isEqualTo(real.get("tier").stringValue());
        assertThat(at500.get("personality").stringValue()).isEqualTo(real.get("personality").stringValue());
        assertThat(at500.get("job").stringValue()).isEqualTo("???");
        assertThat(at500.get("gear").stringValue()).isEqualTo("???");
        assertThat(at500.get("origin").stringValue()).isEqualTo("???");
        assertThat(at500.get("background").stringValue()).isEqualTo("???");
        assertThat(at500.get("relation").stringValue()).isEqualTo("???");

        JsonNode at900 = byId(ClientViewAssembler.status(realStatus(), state(900, "Alex", false)).get("liveCoreData"), "noa");
        assertThat(at900.get("origin").stringValue()).isEqualTo(real.get("origin").stringValue());
        assertThat(at900.get("background").stringValue()).isEqualTo(real.get("background").stringValue().split("\n\n", 2)[0]);
        assertThat(at900.get("relation").stringValue()).isEqualTo("???");
    }

    /** [12] Rowan 이스터에그 중에는 호감도가 최대여도 Noa 잠금 */
    @Test
    void theRowanEasterEggLocksNoaAtAnyAffinity() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(1000, "Alex", true, "NOA_NAME_REVEALED"));
        LeakScanner.assertNoLeak(view, FORBIDDEN);
        assertThat(view.get("npcs").get(0).get("name").stringValue()).isEqualTo("???");
    }

    /** [13] Echo는 ECHO_ENCOUNTERED 전에는 없는 것으로 처리, Alex 플레이어에게만 존재 */
    @Test
    void echoDoesNotExistUntilSheHasBeenEncountered() {
        ObjectNode view = ClientViewAssembler.status(realStatus(), state(0, "Alex", false));
        assertThat(byId(view.get("npcs"), "echo")).isNull();
        assertThat(byId(view.get("relationships"), "echo")).isNull();
        assertThat(byId(view.get("liveCoreData"), "echo")).isNull();
        assertThat(view.get("npcMemory").has("Echo")).isFalse();

        ObjectNode met = ClientViewAssembler.status(realStatus(), state(0, "Alex", false, "ECHO_ENCOUNTERED"));
        assertThat(byId(met.get("npcs"), "echo")).isNotNull();
        assertThat(met.get("npcMemory").has("Echo")).isTrue();

        // Alex 캐릭터에게만 존재
        ObjectNode other = ClientViewAssembler.status(realStatus(), state(0, "Jules", false, "ECHO_ENCOUNTERED"));
        assertThat(byId(other.get("npcs"), "echo")).isNull();
    }

    /** [14] 코어 데이터만 단독으로 가려서 제공 가능 */
    @Test
    void coreDataAloneCanBeServedTheSameWay() {
        ArrayNode core = ClientViewAssembler.coreData(realStatus().get("liveCoreData"), state(0, "Alex", false));
        LeakScanner.assertNoLeak(core, FORBIDDEN);
        assertThat(byId(core, "rowan")).isNotNull();
    }

    /** [15] 가림 처리 없는 원본 상태는 LeakScanner 가 반드시 유출로 검출 (아니면 위 테스트들이 무의미) */
    @Test
    void theLeakScannerReallyFindsWhatItIsLookingFor() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> LeakScanner.assertNoLeak(realStatus(), FORBIDDEN))
                .isInstanceOf(AssertionError.class).hasMessageContaining("leaked");
        assertThat(FORBIDDEN).contains("Noa", "Noa").doesNotContain("N0-A").hasSizeGreaterThan(8);    // 코드네임은 의도적으로 노출
    }

    /** [16] 객체가 아닌 상태 입력은 IllegalArgumentException */
    @Test
    void aStatusThatIsNotAnObjectIsRejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ClientViewAssembler.status(MAPPER.readTree("[]"), state(0, "Alex", false)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
