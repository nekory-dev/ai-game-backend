package dev.abandoned.aigame.game.session.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import dev.abandoned.aigame.view.LeakScanner;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** 평문 내보내기는 각 메시지를 해당 메시지를 만든 턴의 게이트로 마스킹. 슬롯 복사, 불러오기, 되감기 후에도 턴별 게이트 유지. */
@Import(FakeGeminiConfig.class)
class GameExportApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired GameMessageRepository messages;

    private static final List<String> FORBIDDEN = LeakScanner.forbiddenForNoa(new ClasspathGameData());

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);

    @BeforeEach
    void reset() { gemini.reset(); }

    /** [1] Noa 관계(id:호감도)를 포함한 상태 모델 응답 JSON 생성 */
    private static String statusJson(String... relationships) {
        StringBuilder rels = new StringBuilder();
        for (String r : relationships) {
            String[] p = r.split(":");
            rels.append(rels.isEmpty() ? "" : ",").append("{\"targetId\":\"").append(p[0]).append("\",\"targetName\":\"Noa\",\"affinity\":").append(p[1]).append("}");
        }
        return "{\"thinking\":\"x\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"survivalChance\":95,"
                + "\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[" + rels + "],\"narrativeLog\":[],\"npcMemory\":[]}";
    }

    /** [2] Alex 프리셋으로 새 게임 생성 (201), sessionId 반환 */
    private String newGame(Session s) throws Exception {
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    /** [3] 서사와 상태 응답을 큐에 넣고 한 턴 진행 (200 기대) */
    private void turn(Session s, String id, String message, String narrative, String status) throws Exception {
        gemini.answer(narrative);
        gemini.answer(status);
        as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", message))).andExpect(status().isOk());
    }

    /** [4] 내보내기 조회 (200, 캐시 금지 헤더 확인) 후 JSON 반환 */
    private JsonNode export(Session s, String id) throws Exception {
        var res = as(s, get("/api/game/sessions/" + id + "/export")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", allOf(containsString("no-store"), containsString("private")))).andReturn();
        return json.readTree(res.getResponse().getContentAsString());
    }

    /** [5] 3턴 진행: Noa 등장(호감도 120), 이름 공개(150), 티어 공개(300). 각 서사에 이름과 티어 포함 */
    private String playThree(Session u) throws Exception {
        String id = newGame(u);
        turn(u, id, "간다", "복도 끝에서 Noa가 나타났다. Noa의 티어는 70이다.", statusJson("noa:120"));
        turn(u, id, "이름을 묻는다", "Noa가 이름을 밝혔다. [ IDENTITY_REVEALED : NOA_NAME ] Noa의 티어는 70이다.", statusJson("noa:150"));
        turn(u, id, "더 묻는다", "Noa가 웃었다. Noa의 티어는 70이다.", statusJson("noa:300"));
        return id;
    }

    /** [6] 내보내기에서 해당 턴 번호의 모델 메시지 내용 추출 */
    private static String model(JsonNode export, int turnNo) {          // 메시지 순서: 0번 환영 메시지, 이후 user/model 쌍
        return export.get("messages").get(turnNo * 2).get("content").stringValue();
    }

    /** [7] 턴마다 해당 턴 종료 시점의 게이트로 마스킹되는지 검증 */
    @Test
    void everyTurnIsMaskedAsOfTheEndOfItsOwnTurn() throws Exception {
        var u = newUser();
        String id = playThree(u);
        JsonNode export = export(u, id);
        assertThat(export.get("messages").size()).isEqualTo(7);
        assertThat(export.get("messages").get(0).get("role").stringValue()).isEqualTo("model");
        assertThat(export.get("messages").get(1).get("role").stringValue()).isEqualTo("user");
        assertThat(export.get("messages").get(1).has("thinking")).isFalse();

        // 1턴: 아직 아무것도 공개 전
        assertThat(model(export, 1)).contains("{{NOA_NAME}}").doesNotContain("Noa");
        assertThat(model(export, 1)).contains("{{NOA_TIER}}").doesNotContain("70");
        // 2턴: 이름 공개 턴, 이름은 이 턴부터 노출하고 티어는 계속 가림
        assertThat(model(export, 2)).contains("Noa가 이름을 밝혔다").doesNotContain("{{NOA_NAME}}");
        assertThat(model(export, 2)).contains("{{NOA_TIER}}").doesNotContain("티어는 70");
        // 3턴: 임계값 도달로 티어 공개
        assertThat(model(export, 3)).contains("Noa가 웃었다").contains("Noa의 티어는 70이다").doesNotContain("{{");

        // 화면의 채팅은 현재 게이트 기준: 전부 공개
        String view = as(u, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString();
        assertThat(view).contains("Noa가 나타났다").doesNotContain("{{NOA_NAME}}가 나타났다");
    }

    /** [8] 해금 전 내보내기에 Noa 정보 미포함 검증 */
    @Test
    void beforeTheUnlockTheExportHoldsNothingOfHer() throws Exception {
        var u = newUser();
        String id = newGame(u);
        turn(u, id, "간다", "복도 끝에서 Noa가 나타났다. Noa의 티어는 70이다.", statusJson("noa:120"));
        JsonNode export = export(u, id);
        LeakScanner.assertNoLeak(export, FORBIDDEN);
        assertThat(export.toString()).doesNotContain("Noa");
    }

    /** [9] 내보내기는 소유자만 조회 가능 (타인과 없는 세션 404, 비로그인 401) 검증 */
    @Test
    void theExportBelongsToItsOwner() throws Exception {
        var u = newUser();
        String id = newGame(u);
        as(newUser(), get("/api/game/sessions/" + id + "/export")).andExpect(status().isNotFound());
        mvc.perform(get("/api/game/sessions/" + id + "/export")).andExpect(status().isUnauthorized());
        as(u, get("/api/game/sessions/00000000-0000-0000-0000-000000000000/export")).andExpect(status().isNotFound());
    }

    /** [10] 저장된 메시지마다 해당 턴의 게이트(JSON) 보관 검증 */
    @Test
    void everyStoredMessageKeepsTheGateOfItsTurn() throws Exception {
        var u = newUser();
        String id = playThree(u);
        var stored = messages.findAllOf(id);
        assertThat(stored).allSatisfy(m -> assertThat(m.getGateJson()).isNotNull());
        JsonNode first = json.readTree(stored.get(1).getGateJson());          // 1턴
        JsonNode second = json.readTree(stored.get(3).getGateJson());         // 2턴: 사용자 메시지도 해당 턴 종료 시점 게이트를 가짐
        JsonNode third = json.readTree(stored.get(6).getGateJson());
        assertThat(first.get("a").get("noa").asInt()).isEqualTo(120);
        assertThat(first.get("m").toString()).doesNotContain("NOA_NAME_REVEALED");
        assertThat(second.get("a").get("noa").asInt()).isEqualTo(150);
        assertThat(second.get("m").toString()).contains("NOA_NAME_REVEALED");
        assertThat(third.get("a").get("noa").asInt()).isEqualTo(300);
        assertThat(stored.get(3).getGateJson()).isEqualTo(stored.get(4).getGateJson());
    }

    /** [11] 슬롯 복사본과 불러온 게임이 턴별 게이트 유지 검증 */
    @Test
    void aSlotCopyAndALoadedGameKeepThePerTurnGates() throws Exception {
        var u = newUser();
        String id = playThree(u);
        JsonNode original = export(u, id);
        as(u, jsonBody(put("/api/game/slots/2"), Map.of("sessionId", id))).andExpect(status().isOk());
        String loadedId = json.readTree(as(u, post("/api/game/slots/2/load")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("sessionId").stringValue();
        JsonNode loaded = export(u, loadedId);
        // 저장본은 같은 이야기를 가짐 (저장 안내 메시지는 저장한 원본 게임에만 존재)
        for (int i = 0; i < original.get("messages").size(); i++) assertThat(loaded.get("messages").get(i)).isEqualTo(original.get("messages").get(i));
        assertThat(model(loaded, 1)).contains("{{NOA_NAME}}");
        assertThat(model(loaded, 3)).contains("Noa가 웃었다");
        assertThat(messages.findAllOf(loadedId)).allSatisfy(m -> assertThat(m.getGateJson()).isNotNull());
    }

    /** [12] 되감기 후 남은 턴의 게이트 유지 검증 */
    @Test
    void aRewindKeepsTheGatesOfTheTurnsThatRemain() throws Exception {
        var u = newUser();
        String id = playThree(u);
        JsonNode rewound = json.readTree(as(u, post("/api/game/slots/-1/load")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode export = export(u, rewound.get("sessionId").stringValue());
        assertThat(export.get("messages").size()).isEqualTo(5);                 // 환영 메시지 + 2턴 (3번째 턴은 취소됨)
        assertThat(model(export, 1)).contains("{{NOA_NAME}}").doesNotContain("Noa");
        assertThat(model(export, 2)).contains("Noa가 이름을 밝혔다").contains("{{NOA_TIER}}");   // 2턴은 그대로: 이름 공개, 티어 비공개
    }

    /** [13] 게이트가 저장되지 않은 이전 데이터는 상태 스냅샷 기준으로 대체 검증 */
    @Test
    void rowsFromBeforeTheGateWasKeptFallBackToTheirStatusSnapshot() throws Exception {
        var u = newUser();
        String id = playThree(u);
        // 이전 데이터 형태 재현: 저장된 게이트 없음
        for (var m : messages.findAllOf(id)) messages.save(m.gate(null));
        JsonNode export = export(u, id);
        assertThat(model(export, 1)).contains("{{NOA_NAME}}").doesNotContain("Noa");     // 자체 스냅샷의 호감도 120
        assertThat(model(export, 3)).contains("Noa가 웃었다");
    }
}
