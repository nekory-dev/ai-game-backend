package dev.abandoned.aigame.game.session.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** 실제 턴 흐름에서 NPC 기억의 변형 키가 하나로 정리되고 갱신 시각이 status 밖에 저장되는지 검증. */
@Import(FakeGeminiConfig.class)
class NpcMemoryApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired JdbcTemplate jdbc;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);

    @BeforeEach
    void reset() { gemini.reset(); }

    private static String statusJson(String memoryJson) {
        return "{\"thinking\":\"분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
                + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"기록\"],\"npcMemory\":" + memoryJson + "}";
    }

    private String turn(Session s, String id, String message, String memoryJson) throws Exception {
        gemini.answer("서사: " + message);
        gemini.answer(statusJson(memoryJson));
        as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", message))).andExpect(status().isOk());
        return jdbc.queryForObject("select state from game_session where id = ?", String.class, id);
    }

    /** [1] 같은 인물을 괄호와 띄어쓰기만 다르게 적어도 기억은 한 항목이고 최신 문장이 남는다 */
    @Test
    void variantNamesCollapseIntoTheLatestMemoryAndTimestampsStayOutsideTheStatus() throws Exception {
        var u = newUser();
        var res = as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        String id = json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();

        String first = turn(u, id, "첫 입력", "[{\"name\":\"디저트 가게 주인\",\"memory\":\"첫 기억\"},{\"name\":\"Wren\",\"memory\":\"Wren 기억\"}]");
        JsonNode memory1 = json.readTree(first).get("status").get("npcMemory");
        assertThat(memory1.size()).isEqualTo(2);
        long firstAt = json.readTree(first).get("npcMemoryAt").get("디저트 가게 주인").asLong();
        assertThat(firstAt).isGreaterThan(0);

        Thread.sleep(5);
        String second = turn(u, id, "둘째 입력", "[{\"name\":\"디저트가게주인\",\"memory\":\"새 기억\"}]");
        JsonNode state2 = json.readTree(second);
        JsonNode memory2 = state2.get("status").get("npcMemory");
        assertThat(List.copyOf(memory2.propertyNames())).as("같은 인물 하나와 다른 인물").containsExactlyInAnyOrder("디저트가게주인", "Wren");
        assertThat(memory2.get("디저트가게주인").stringValue()).isEqualTo("새 기억");
        assertThat(memory2.get("Wren").stringValue()).isEqualTo("Wren 기억");
        assertThat(state2.get("npcMemoryAt").get("디저트가게주인").asLong()).isGreaterThan(firstAt);
        assertThat(state2.get("npcMemoryAt").get("Wren").asLong()).as("바뀌지 않은 항목은 시각 유지").isEqualTo(json.readTree(first).get("npcMemoryAt").get("Wren").asLong());
        assertThat(state2.get("status").has("npcMemoryAt")).as("시각은 status(프롬프트, 뷰) 안에 없다").isFalse();

        // 화면 응답에도 시각이 새지 않는다
        String view = as(u, get("/api/game/sessions/" + id)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(view).doesNotContain("npcMemoryAt");
    }

    private static String npcJson(String name, String id) {
        return "{\"name\":\"" + name + "\",\"age\":\"20대\",\"gender\":\"여성\",\"tier\":\"15\",\"specialty\":\"용병\",\"status\":\"활동 중\",\"action\":\"대기\",\"id\":\"" + id + "\"}";
    }

    private static String statusWithScene(String npcsJson, String memoryJson) {
        return "{\"thinking\":\"분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
                + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[" + npcsJson + "],\"relationships\":[],\"narrativeLog\":[\"기록\"],\"npcMemory\":" + memoryJson + "}";
    }

    /** [2] 서사 요청에 직전 장면과 입력에서 언급된 인물의 기억만 실리고 나머지는 실리지 않는다 */
    @Test
    void theNarrativeRequestCarriesOnlyTheMemoriesOfSceneAndMentionedNpcs() throws Exception {
        var u = newUser();
        var res = as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        String id = json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();

        gemini.answer("첫 서사");
        gemini.answer(statusWithScene(npcJson("Wren (Wren)", "wren"),
                "[{\"name\":\"Wren\",\"memory\":\"Wren는 Alex의 곁을 지킨다\"},{\"name\":\"Jules\",\"memory\":\"Jules는 정비소에 있다\"},{\"name\":\"바텐더\",\"memory\":\"바텐더는 Alex을 내쫓았다\"}]"));
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "첫 입력"))).andExpect(status().isOk());
        assertThat(finalMessageOfLastStory()).as("첫 턴에는 기억이 없어 요청이 이전과 같다").doesNotContain("인물 기억");

        gemini.answer("둘째 서사");
        gemini.answer(statusWithScene(npcJson("Wren (Wren)", "wren"), "[]"));
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "Jules를 찾아간다"))).andExpect(status().isOk());
        String second = finalMessageOfLastStory();
        assertThat(second).contains("[ 인물 기억").contains("- Wren: Wren는 Alex의 곁을 지킨다").contains("- Jules: Jules는 정비소에 있다");
        assertThat(second).doesNotContain("바텐더는 Alex을 내쫓았다");
        assertThat(second.indexOf("- Wren")).as("직전 장면이 먼저").isLessThan(second.indexOf("- Jules"));
    }

    private String finalMessageOfLastStory() {
        var stories = gemini.calls().stream().filter(c -> c.config() == null || !c.config().has("responseSchema")).toList();
        var contents = stories.get(stories.size() - 1).contents();
        return contents.get(contents.size() - 1).get("parts").get(0).get("text").stringValue();
    }
}
