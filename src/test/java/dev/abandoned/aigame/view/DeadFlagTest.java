package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 사망 여부(dead) 필드 검증: 화면이 상태 문자열을 비교하지 않도록 서버가 판정한 값을 내려준다. */
class DeadFlagTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final GateState STATE = new GateState("Alex", Map.of("noa", 0.0, "echo", 0.0), Set.of(), false, false, "salt");

    /** [1] 한국어와 영어 사망 표기는 사망, 그 외 상태는 생존으로 판정 */
    @Test
    void deadIsDecidedFromEveryKnownSpelling() {
        assertThat(StatusText.isDead("사망")).isTrue();
        assertThat(StatusText.isDead("사망 (Deceased)")).isTrue();
        assertThat(StatusText.isDead("Dead")).isTrue();
        assertThat(StatusText.isDead("deceased")).isTrue();
        assertThat(StatusText.isDead("정상")).isFalse();
        assertThat(StatusText.isDead("부상")).isFalse();
        assertThat(StatusText.isDead("")).isFalse();
        assertThat(StatusText.isDead(null)).isFalse();
    }

    /** [2] 뷰의 NPC 목록 항목마다 dead 필드가 실제 상태 기준으로 붙고, 저장된 원본은 바뀌지 않음 */
    @Test
    void everyNpcInTheViewCarriesTheDeadFlag() {
        ObjectNode real = (ObjectNode) MAPPER.readTree("""
                {"npcs":[{"id":"a","name":"가","status":"사망"},{"id":"b","name":"나","status":"Dead"},{"id":"c","name":"다","status":"정상"}],
                 "allEncounteredNPCs":[{"id":"a","name":"가","status":"Deceased"}]}""");
        ObjectNode view = ClientViewAssembler.status(real, STATE);
        assertThat(view.get("npcs").get(0).get("dead").asBoolean()).isTrue();
        assertThat(view.get("npcs").get(1).get("dead").asBoolean()).isTrue();
        assertThat(view.get("npcs").get(2).get("dead").asBoolean()).isFalse();
        assertThat(view.get("allEncounteredNPCs").get(0).get("dead").asBoolean()).isTrue();
        JsonNode original = real.get("npcs").get(0);
        assertThat(original.has("dead")).isFalse();
    }
}
