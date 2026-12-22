package dev.abandoned.aigame.game.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** 비밀 설정(AI 전용): 프롬프트에는 들어가고, 이용자 응답 어디에도 없으며, 개발자 모드 인물 설정 뷰에서만 보이는지 검증. */
@Import(FakeGeminiConfig.class)
class SecretNoteApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);
    private static final String STATUS = "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
            + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"한 줄 기록\"],\"npcMemory\":[]}";
    /** wren.md 비밀 설정의 고유 구절 */
    private static final String SECRET_PHRASE = "샘플 비밀 설정입니다";

    @BeforeEach
    void reset() { gemini.reset(); }

    private String newGame(Session s) throws Exception {
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    /** [1] 한 턴 진행 후 서사 요청에 Wren 비밀 설정이 들어가고, 같은 응답 본문에는 없다 */
    @Test
    void theSecretReachesThePromptButNotTheTurnResponse() throws Exception {
        var player = newUser();
        String id = newGame(player);
        gemini.answer("서사 본문");
        gemini.answer(STATUS);
        String body = as(player, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "문을 연다")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var story = gemini.calls().get(0);
        StringBuilder sent = new StringBuilder();
        for (JsonNode c : story.contents()) for (JsonNode p : c.get("parts")) sent.append(p.path("text").asString(""));
        for (String si : gemini.systemInstructions()) sent.append(si);
        assertThat(sent.toString()).contains(SECRET_PHRASE);
        assertThat(sent.toString()).contains("Secret directive");
        assertThat(body).doesNotContain(SECRET_PHRASE).doesNotContain("secretNote");
    }

    /** [2] 이용자에게 가는 전체 뷰, 불러오기, 내보내기에 비밀 설정이 없다 */
    @Test
    void noUserFacingResponseCarriesTheSecret() throws Exception {
        var player = newUser();
        String id = newGame(player);
        for (String path : new String[] {"/api/game/sessions/" + id, "/api/game/sessions/" + id + "/export"}) {
            var res = as(player, get(path));
            if (res.andReturn().getResponse().getStatus() != 200) continue;
            String body = res.andReturn().getResponse().getContentAsString();
            assertThat(body).as(path).doesNotContain(SECRET_PHRASE).doesNotContain("secretNote").doesNotContain("Secret directive");
        }
    }

    /** [3] 개발자 모드 인물 설정 뷰: 개발자는 Wren 비밀 설정을 보고, 일반 이용자는 404 */
    @Test
    void onlyDevelopersSeeTheCharacterSettings() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        JsonNode view = json.readTree(as(dev, get("/api/game/sessions/" + id + "/dev/characters")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode wren = null;
        JsonNode alex = null;
        for (JsonNode c : view.get("characters")) {
            if ("wren".equals(c.get("id").stringValue())) wren = c;
            if ("alex".equals(c.get("id").stringValue())) alex = c;
        }
        assertThat(wren).isNotNull();
        assertThat(wren.get("secretNote").stringValue()).contains(SECRET_PHRASE);
        assertThat(wren.get("secretInPrompt").asBoolean()).isTrue();
        assertThat(wren.get("background").stringValue()).doesNotContain(SECRET_PHRASE);   // 공개 설정에는 없다
        assertThat(alex).isNotNull();
        assertThat(alex.get("secretNote").isNull()).isTrue();

        var player = newUser();
        String pid = newGame(player);
        as(player, get("/api/game/sessions/" + pid + "/dev/characters")).andExpect(status().isNotFound());
    }
}
