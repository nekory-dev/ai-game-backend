package dev.abandoned.aigame.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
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

/** 실제 턴 API 에서 비용이 기록되고 한도가 모델 호출 전에 적용되는지 검증 (모델은 가짜). */
@Import(FakeGeminiConfig.class)
class BudgetApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired UsageLogRepository logs;
    @Autowired UserRepository users;
    @Autowired Pricing pricing;
    @Autowired JdbcTemplate jdbc;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트", "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.", "initialTier", 45);

    private static final String STATUS = "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
            + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"한 줄 기록\"],\"npcMemory\":[]}";

    @BeforeEach
    void reset() { gemini.reset(); }

    private long idOf(Session s) { return users.findByEmail(s.email()).orElseThrow().getId(); }

    private String newGame(Session s) throws Exception {
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    private org.springframework.test.web.servlet.ResultActions play(Session s, String id, String message) throws Exception {
        return as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", message)));
    }

    /** 일일 한도(300원 = 217,391 마이크로 USD)를 넘기는 기록을 오늘 시각으로 추가 */
    private void exhaustToday(long userId) {
        logs.save(new UsageLog(userId, "filler", 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), 400_000, System.currentTimeMillis()));
    }

    /** [1] 한 턴이 서사, 상태 두 패스와 임베딩 두 건(검색 질의, 저장)의 사용량을 모델 단가로 환산해 기록 */
    @Test
    void aTurnRecordsOneRowPerPassWithItsCost() throws Exception {
        var u = newDeveloper();
        String id = newGame(u);
        gemini.answer("문이 열렸다.");
        gemini.answer(STATUS);
        JsonNode turn = json.readTree(play(u, id, "문을 연다").andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode shown = turn.get("appended").get(1).get("usage");       // 개발자 모니터가 보는 사용량: 패스별 캐시 토큰 포함
        assertThat(shown.get("pass1").get("cached").asInt()).isEqualTo(5);
        assertThat(shown.get("pass2").get("cached").asInt()).isEqualTo(5);

        waitFor(() -> logs.findAll().stream().filter(l -> l.getUserId() == idOf(u)).count() == 4);   // 저장 임베딩은 응답 뒤 백그라운드에서 기록
        List<UsageLog> all = logs.findAll().stream().filter(l -> l.getUserId() == idOf(u)).sorted(java.util.Comparator.comparingInt(UsageLog::getPassNo)).toList();
        assertThat(all).extracting(UsageLog::getPassNo).containsExactly(1, 2, 5, 5);
        List<UsageLog> rows = all.subList(0, 2);
        assertThat(rows.get(0).getModel()).startsWith("gemini-3.");
        assertThat(rows.get(1).getModel()).contains("lite");
        for (UsageLog row : all) {
            Pricing.Tokens t = new Pricing.Tokens(row.getPromptTokens(), row.getCachedTokens(), row.getOutputTokens(), row.getThoughtTokens());
            assertThat(row.getCostMicroUsd()).isPositive().isEqualTo(pricing.costMicroUsd(row.getModel(), t));
            assertThat(row.getSessionId()).isEqualTo(id);
        }
        // 개발자 모니터가 보는 모델과 비용은 서버가 usage_log 와 같은 식으로 계산한 값이다 (화면에 단가표가 없다)
        assertThat(shown.get("pass1").get("model").asString()).isEqualTo(rows.get(0).getModel());
        assertThat(shown.get("pass2").get("model").asString()).isEqualTo(rows.get(1).getModel());
        assertThat(shown.get("pass1").get("costUsd").asDouble()).isEqualTo(rows.get(0).getCostMicroUsd() / 1_000_000d);
        assertThat(shown.get("pass2").get("costUsd").asDouble()).isEqualTo(rows.get(1).getCostMicroUsd() / 1_000_000d);
        assertThat(shown.get("pass1").has("cacheSavedKrw")).isTrue();      // 캐시로 아낀 비용도 서버가 계산한다
        assertThat(shown.get("totalCostUsd").asDouble()).isCloseTo(all.stream().mapToLong(UsageLog::getCostMicroUsd).sum() / 1_000_000d, org.assertj.core.data.Offset.offset(0.000001));   // 합계에 임베딩 포함
    }

    /** [2] 상태 패스가 실패해도 이미 호출한 서사 패스 비용은 기록으로 남음 */
    @Test
    void aFailedStatusPassStillLeavesTheNarrativeCost() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.answer("서사입니다.");
        gemini.answer("not json");
        play(u, id, "입력");

        List<UsageLog> rows = logs.findAll().stream().filter(l -> l.getUserId() == idOf(u)).toList();
        assertThat(rows).extracting(UsageLog::getPassNo).contains(1);
    }

    /** [3] 일일 한도에 도달한 사용자의 턴은 429 이고 모델은 호출되지 않음 */
    @Test
    void aPlayerOverTheDailyLimitIsRefusedBeforeTheModelIsCalled() throws Exception {
        var u = newUser();
        String id = newGame(u);
        exhaustToday(idOf(u));
        int callsBefore = gemini.calls().size();      // 게임 생성 때의 캐릭터 시트 호출은 제외하고 턴의 호출만 센다
        play(u, id, "문을 연다").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DAILY_BUDGET_EXCEEDED"))
                .andExpect(jsonPath("$.error").value("오늘 사용 가능한 AI 대화 한도에 도달했습니다. 내일 0시에 초기화됩니다."));
        assertThat(gemini.calls()).hasSize(callsBefore);
    }

    /** [4] 한도에 걸린 사용자와 무관한 다른 사용자의 턴은 정상 진행 */
    @Test
    void otherPlayersKeepPlaying() throws Exception {
        var blocked = newUser();
        exhaustToday(idOf(blocked));
        var other = newUser();
        String id = newGame(other);
        gemini.answer("문이 열렸다.");
        gemini.answer(STATUS);
        play(other, id, "문을 연다").andExpect(status().isOk());
    }

    /** [5] 관리자는 일일 한도를 넘겨도 계속 플레이 */
    @Test
    void anAdminKeepsPlayingPastTheLimit() throws Exception {
        var u = newUser();
        jdbc.update("update users set role = 'admin' where id = ?", idOf(u));
        String id = newGame(u);
        exhaustToday(idOf(u));
        gemini.answer("문이 열렸다.");
        gemini.answer(STATUS);
        play(u, id, "문을 연다").andExpect(status().isOk());
    }

    /** [6] 서사 패스 후 이어지는 상태 패스(/status)는 같은 턴의 연속이라 한도에 걸리지 않고, 재시도(/retry-status)는 한도를 적용 */
    @Test
    void retryingTheStatusPassIsLimitedButFinishingTheOpenTurnIsNot() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.answer("서사입니다.");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "입력", "stage", "narrative"))).andExpect(status().isOk());
        gemini.answer("not json");
        as(u, post("/api/game/sessions/" + id + "/status")).andExpect(status().isOk()).andExpect(jsonPath("$.flags.pass2Failed").value(true));

        exhaustToday(idOf(u));
        as(u, post("/api/game/sessions/" + id + "/retry-status")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DAILY_BUDGET_EXCEEDED"));
        as(u, post("/api/game/sessions/" + id + "/skip-status")).andExpect(status().isOk());        // 건너뛰기는 비용이 없어 항상 가능
    }

    /** [7] 한도에 닿은 사용자는 새 게임을 만들 수 없고(429) 모델도 호출되지 않음 */
    @Test
    void aPlayerOverTheLimitCannotStartANewGame() throws Exception {
        var u = newUser();
        exhaustToday(idOf(u));
        int callsBefore = gemini.calls().size();
        as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DAILY_BUDGET_EXCEEDED"));
        assertThat(gemini.calls()).hasSize(callsBefore);
        as(u, get("/api/game/current")).andExpect(status().isNotFound());                      // 게임이 만들어지지 않음
    }

    /** [8] 관리자는 한도를 넘어도 새 게임을 만들 수 있음 */
    @Test
    void anAdminCanStartAGamePastTheLimit() throws Exception {
        var u = newUser();
        jdbc.update("update users set role = 'admin' where id = ?", idOf(u));
        exhaustToday(idOf(u));
        as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated());
    }

    /** [9] 한도에 닿은 사용자는 인물 승격과 커스텀 인물 추가(모델 호출)도 거절됨. 입력 오류(400)는 한도보다 먼저 판정 */
    @Test
    void aPlayerOverTheLimitCannotMakeModelCallsThroughTheNpcRoutes() throws Exception {
        var u = newUser();
        String id = newGame(u);
        exhaustToday(idOf(u));
        int callsBefore = gemini.calls().size();
        as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs/promote"), Map.of("npcName", "상인 쿠로"))).andExpect(status().isTooManyRequests());
        as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs"), Map.of("profile", Map.of("name", "쿠로", "age", "30", "gender", "남성"))))
                .andExpect(status().isTooManyRequests());
        as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs/promote"), Map.of("npcName", " "))).andExpect(status().isBadRequest());
        assertThat(gemini.calls()).hasSize(callsBefore);
    }

    /** 백그라운드 작업(저장 임베딩 비용 기록)이 끝나길 최대 5초 기다림 */
    private static void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out waiting for a background task");
            Thread.sleep(25);
        }
    }
}
