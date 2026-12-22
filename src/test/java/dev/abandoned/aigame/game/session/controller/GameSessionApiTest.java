package dev.abandoned.aigame.game.session.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.game.ClasspathGameData;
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
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** 게임 세션 생성, 조회 API 검증: 로그인 필요, 소유자 한정 조회, 프로필 검증, 위조 관계값 차단, 시작 시 스포일러 미노출. */
@Import(FakeGeminiConfig.class)
class GameSessionApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;

    private static final List<String> FORBIDDEN = LeakScanner.forbiddenForNoa(new ClasspathGameData());

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);

    @BeforeEach
    void resetGemini() { gemini.reset(); }

    /** [1] 게임 생성 (201 기대) 후 응답 JSON 반환 */
    private JsonNode create(Session s, Object body) throws Exception {
        MvcResult res = as(s, jsonBody(post("/api/game/sessions"), body)).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString());
    }

    /** [2] 비로그인 생성, 조회 시 401 검증 */
    @Test
    void requiresLogin() throws Exception {
        mvc.perform(jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/game/sessions/some-id")).andExpect(status().isUnauthorized());
    }

    /** [3] 프리셋 새 게임: 환영 메시지만 포함, Noa와 Echo 정보 미노출 검증 */
    @Test
    void aNewPresetGameStartsWithTheWelcomeMessageAndNoSpoilers() throws Exception {
        var u = newUser();
        var res = as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", allOf(containsString("no-store"), containsString("private"))))
                .andExpect(jsonPath("$.sessionId").isString())
                .andExpect(jsonPath("$.messages", hasSize(1)))
                .andExpect(jsonPath("$.messages[0].role").value("model"))
                .andExpect(jsonPath("$.messages[0].content", containsString("NAME: Alex")))
                .andExpect(jsonPath("$.status.npcs", hasSize(1)))
                .andExpect(jsonPath("$.status.tier").value(45))
                .andExpect(jsonPath("$.flags.isEasterEggActive").value(false))
                .andExpect(jsonPath("$.gate.noaName").value(false))
                .andExpect(jsonPath("$.gate.echoVisible").value(false))
                .andReturn();
        String body = res.getResponse().getContentAsString();
        LeakScanner.assertNoLeak(body, FORBIDDEN);
        assertThat(body).doesNotContain("\"noa\"").doesNotContain("Echo").doesNotContain("\"echo\"");
        JsonNode view = json.readTree(body);
        assertThat(view.has("liveCoreData")).isFalse();                 // 핵심 데이터는 coreData 로 한 번만 전달
        assertThat(view.get("status").has("liveCoreData")).isFalse();
        assertThat(view.get("coreData").size()).isGreaterThan(4);
    }

    /** [4] 세션 재조회는 소유자만 가능 (타인과 없는 세션 404) 검증 */
    @Test
    void theSessionCanBeReadAgainAndOnlyByItsOwner() throws Exception {
        var owner = newUser();
        String id = create(owner, Map.of("profile", ALEX)).get("sessionId").stringValue();

        as(owner, get("/api/game/sessions/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(id)).andExpect(jsonPath("$.messages", hasSize(1)));
        as(newUser(), get("/api/game/sessions/" + id)).andExpect(status().isNotFound());
        as(owner, get("/api/game/sessions/00000000-0000-0000-0000-000000000000")).andExpect(status().isNotFound());
    }

    /** [5] 프로필 검증 실패 시 400, 알 수 없는 필드 제거 검증 */
    @Test
    void theProfileIsValidatedAndCleaned() throws Exception {
        var u = newUser();
        as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", Map.of("name", "", "age", "1")))).andExpect(status().isBadRequest());
        as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", Map.of("name", "x".repeat(41))))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", startsWith("profile.name")));
        as(u, jsonBody(post("/api/game/sessions"), "{}")).andExpect(status().isBadRequest());
        as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", Map.of("name", "a", "initialTier", 99999)))).andExpect(status().isBadRequest());

        // 알 수 없는 필드는 버림, 저장 프로필에 도달 금지
        JsonNode view = create(u, Map.of("profile", Map.of("name", "무명", "age", "30", "gender", "남성", "tier", "10", "cyberware", "", "background", "x", "isAdmin", true)));
        assertThat(view.get("profile").has("isAdmin")).isFalse();
    }

    /** [6] 커스텀 캐릭터가 위조 호감도로 숨김 인물을 해금한 채 시작 불가, Rowan 시작값 299 상한 검증 */
    @Test
    void aCustomCharacterCannotStartWithTheHiddenCharactersAlreadyUnlocked() throws Exception {
        var u = newUser();
        // 설정 화면이 커스텀 캐릭터의 시작 호감도를 전송하므로, 위조값으로 전체 해금 시도 차단
        JsonNode view = create(u, Map.of(
                "profile", Map.of("name", "무명", "age", "30", "gender", "남성", "tier", "10", "cyberware", "", "background", "x"),
                "relationships", List.of(
                        Map.of("targetId", "noa", "targetName", "Noa", "affinity", 1000),
                        Map.of("targetId", "rowan", "targetName", "Rowan", "affinity", 1000),
                        Map.of("targetId", "echo", "targetName", "Echo", "affinity", 1000))));
        assertThat(view.get("gate").get("noaName").booleanValue()).isFalse();
        assertThat(view.get("gate").get("noaStats").booleanValue()).isFalse();
        assertThat(view.get("gate").get("rowanPromoted").booleanValue()).isFalse();
        assertThat(view.get("gate").get("echoVisible").booleanValue()).isFalse();
        LeakScanner.assertNoLeak(view, FORBIDDEN);

        // Rowan는 공개 인물이므로 상한 적용된 시작값 노출
        JsonNode rowan = null;
        for (JsonNode r : view.get("status").get("relationships")) if ("rowan".equals(r.path("targetId").stringValue())) rowan = r;
        assertThat(rowan.get("affinity").asInt()).isEqualTo(299);
    }

    /** [7] 프리셋 캐릭터의 위조 관계값 무시 검증 */
    @Test
    void forgedRelationshipsOfAPresetCharacterAreIgnored() throws Exception {
        var u = newUser();
        JsonNode view = create(u, Map.of("profile", ALEX, "relationships", List.of(Map.of("targetId", "noa", "targetName", "Noa", "affinity", 1000))));
        assertThat(view.get("gate").get("noaName").booleanValue()).isFalse();
    }
}
