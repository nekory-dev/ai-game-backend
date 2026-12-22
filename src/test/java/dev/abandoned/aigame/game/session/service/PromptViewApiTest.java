package dev.abandoned.aigame.game.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.game.session.repository.TurnPromptStore;
import dev.abandoned.aigame.game.session.service.PromptViewService;
import dev.abandoned.aigame.gemini.support.PromptCapture;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** 개발자 모드 요청 원문 뷰: 관리자 턴만 기록되고, 관리자만 읽으며, 보관 한도와 정리 규칙이 지켜지는지 검증. */
@Import(FakeGeminiConfig.class)
class PromptViewApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired JdbcTemplate jdbc;
    @Autowired TurnPromptStore store;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);
    private static final String STATUS = "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
            + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"한 줄 기록\"],\"npcMemory\":[]}";

    @BeforeEach
    void reset() { gemini.reset(); }

    private String newGame(Session s) throws Exception {
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    /** 서사와 상태 응답을 큐에 넣고 한 턴 진행, 모델 메시지의 seq 반환 */
    private int turn(Session s, String id, String message) throws Exception {
        gemini.answer("서사: " + message);
        gemini.answer(STATUS);
        var res = as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", message))).andExpect(status().isOk()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("appended").get(1).get("seq").asInt();
    }

    private JsonNode prompts(Session s, String id, int seq) throws Exception {
        return json.readTree(as(s, get("/api/game/sessions/" + id + "/messages/" + seq + "/prompts")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private int rows(String id) {
        return jdbc.queryForObject("select count(*) from turn_prompt where session_id = ?", Integer.class, id);
    }

    private static JsonNode passOf(JsonNode view, int pass) {
        for (JsonNode p : view.get("passes")) if (p.get("pass").asInt() == pass) return p;
        throw new AssertionError("no pass " + pass);
    }

    /** [1] 관리자 턴은 두 패스 요청이 구성 요소로 기록되고, 서사 패스 구성 요소를 이으면 실제 마지막 메시지와 같다 */
    @Test
    void aDeveloperTurnStoresBothPassesAsComponents() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        gemini.countTokensReturns(10);
        int seq = turn(dev, id, "문을 연다");

        JsonNode view = prompts(dev, id, seq);
        assertThat(view.get("passes")).hasSize(2);
        JsonNode p1 = passOf(view, 1);
        List<String> groups = new ArrayList<>();
        StringBuilder tail = new StringBuilder();
        for (JsonNode item : p1.get("items")) {
            groups.add(item.get("group").stringValue());
            if (!List.of("SYSTEM", "HISTORY").contains(item.get("group").stringValue())) tail.append(item.get("text").stringValue());
        }
        assertThat(groups).contains("SYSTEM", "DYNAMIC", "USER_INPUT");

        // 서사 요청: 첫 호출의 마지막 contents 항목이 구성 요소를 이은 것과 정확히 같다
        var story = gemini.calls().get(0);
        String actual = story.contents().get(story.contents().size() - 1).get("parts").get(0).get("text").stringValue();
        assertThat(tail.toString()).isEqualTo(actual);
        assertThat(actual).contains("문을 연다");

        JsonNode p2 = passOf(view, 2);
        assertThat(p2.get("items").get(1).get("group").stringValue()).isEqualTo("STATUS_CONTEXT");
        assertThat(gemini.countTokensCalls()).as("처음 조회 때 계산").isGreaterThan(0);
    }

    /** [2] 직접 센 토큰이 응답 usage 와 같으면 OK, 2% 넘게 다르면 WARN, 계산 실패면 UNKNOWN (실패는 저장하지 않아 다음에 다시 시도) */
    @Test
    void theVerdictComparesCountedTokensWithTheBilledOnes() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        gemini.countTokensReturns(10);          // 가짜 모델 응답의 청구 입력 토큰은 10
        int seq = turn(dev, id, "첫 입력");
        JsonNode ok = passOf(prompts(dev, id, seq), 1);
        assertThat(ok.get("billedTokens").asInt()).isEqualTo(10);
        assertThat(ok.get("countedTokens").asInt()).isEqualTo(10);
        assertThat(ok.get("verdict").stringValue()).isEqualTo("OK");
        assertThat(ok.get("diffPercent").asDouble()).isZero();

        assertThat(PromptViewService.verdict(102, 100)).isEqualTo("OK");       // 2% 경계 포함
        assertThat(PromptViewService.verdict(103, 100)).isEqualTo("WARN");
        assertThat(PromptViewService.verdict(97, 100)).isEqualTo("WARN");
        assertThat(PromptViewService.verdict(null, 100)).isEqualTo("UNKNOWN");
        assertThat(PromptViewService.verdict(100, null)).isEqualTo("UNKNOWN");

        gemini.reset();
        gemini.countTokensFails();
        int seq2 = turn(dev, id, "둘째 입력");
        JsonNode failed = passOf(prompts(dev, id, seq2), 1);
        assertThat(failed.get("countedTokens").isNull()).isTrue();
        assertThat(failed.get("verdict").stringValue()).isEqualTo("UNKNOWN");
        gemini.reset();
        gemini.countTokensReturns(10);
        assertThat(passOf(prompts(dev, id, seq2), 1).get("verdict").stringValue()).as("실패는 저장하지 않아 재조회에서 계산").isEqualTo("OK");
    }

    /** [3] 일반 사용자 턴은 기록하지 않고, 관리자가 아니면 어떤 경우에도 404 */
    @Test
    void normalPlayersAreNeitherCapturedNorAllowedToRead() throws Exception {
        var player = newUser();
        String pid = newGame(player);
        int pseq = turn(player, pid, "일반 입력");
        assertThat(rows(pid)).isZero();
        as(player, get("/api/game/sessions/" + pid + "/messages/" + pseq + "/prompts")).andExpect(status().isNotFound());

        var dev = newDeveloper();
        String did = newGame(dev);
        int dseq = turn(dev, did, "관리자 입력");
        assertThat(rows(did)).isEqualTo(2);
        as(player, get("/api/game/sessions/" + did + "/messages/" + dseq + "/prompts")).andExpect(status().isNotFound());   // 일반 사용자
        as(newDeveloper(), get("/api/game/sessions/" + did + "/messages/" + dseq + "/prompts")).andExpect(status().isNotFound());   // 남의 세션은 관리자도 404
        mvc.perform(get("/api/game/sessions/" + did + "/messages/" + dseq + "/prompts")).andExpect(status().isUnauthorized());
        as(dev, get("/api/game/sessions/" + did + "/messages/9999/prompts")).andExpect(status().isNotFound());
    }

    /** [4] 수집 상태는 요청이 끝나면 닫히고 (성공, 오류 모두), 모델 호출이 실패한 턴도 보낸 요청은 남는다 */
    @Test
    void theCollectorIsClosedAfterEveryRequestAndFailedCallsKeepTheirRequest() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        turn(dev, id, "정상 턴");
        assertThat(PromptCapture.active()).isFalse();

        gemini.fail(403, "forbidden");
        var res = as(dev, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "실패할 입력"))).andExpect(status().isOk()).andReturn();
        int errSeq = json.readTree(res.getResponse().getContentAsString()).get("appended").get(1).get("seq").asInt();
        assertThat(PromptCapture.active()).isFalse();
        JsonNode view = prompts(dev, id, errSeq);
        assertThat(view.get("passes")).hasSize(1);
        assertThat(passOf(view, 1).get("items").size()).isGreaterThan(1);
    }

    /** [5] 세션당 최근 10턴만 보관 */
    @Test
    void onlyTheLatestTenTurnsAreKept() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        for (int turn = 1; turn <= 12; turn++) {
            store.save(id, turn * 2, List.of(new PromptCapture.Pass(1, "m", false, List.of(new PromptCapture.Part("SYSTEM", PromptCapture.SYSTEM, "system", "s" + turn)))));
        }
        List<Integer> seqs = jdbc.queryForList("select distinct seq from turn_prompt where session_id = ? order by seq", Integer.class, id);
        assertThat(seqs).hasSize(10).first().isEqualTo(6);
        assertThat(seqs).last().isEqualTo(24);
    }

    /** [6] 압축 저장한 원문이 그대로 복원된다 (긴 한글, 줄바꿈 포함) */
    @Test
    void storedTextRoundTripsThroughGzip() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        String text = ("긴 한글 문장과\n줄바꿈, 따옴표 \" 와 역슬래시 \\ 도 그대로.\n").repeat(500);
        store.save(id, 2, List.of(new PromptCapture.Pass(2, "m", true,
                List.of(new PromptCapture.Part("SYSTEM", PromptCapture.SYSTEM, "system", text), new PromptCapture.Part("STATUS_CONTEXT", 0, "user", "맥락")))));
        var back = store.find(id, 2).get(0);
        assertThat(back.cacheUsed()).isTrue();
        assertThat(back.parts().get(0).text()).isEqualTo(text);
        assertThat(back.parts().get(1).group()).isEqualTo("STATUS_CONTEXT");
        assertThat(jdbc.queryForObject("select length(body) from turn_prompt where session_id = ?", Integer.class, id)).isLessThan(text.length());
    }

    /** [7] 되감기하면 취소된 턴의 원문도 사라지고 이전 턴 것은 남는다 */
    @Test
    void rewindingRemovesThePromptsOfTheUndoneTurn() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        int first = turn(dev, id, "첫 입력");
        int second = turn(dev, id, "둘째 입력");
        assertThat(rows(id)).isEqualTo(4);

        as(dev, post("/api/game/slots/-1/load")).andExpect(status().isOk());
        assertThat(rows(id)).isEqualTo(2);
        prompts(dev, id, first);
        as(dev, get("/api/game/sessions/" + id + "/messages/" + second + "/prompts")).andExpect(status().isNotFound());
    }

    /** [8] 게임을 끝내면 기록도 함께 삭제된다 */
    @Test
    void endingTheGameDeletesTheStoredPrompts() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        turn(dev, id, "입력");
        assertThat(rows(id)).isEqualTo(2);
        as(dev, delete("/api/game/sessions/" + id)).andExpect(status().isOk());
        assertThat(rows(id)).isZero();
    }

    /** [9] 서사 패스만 먼저 진행해도 기록되고, 이어서 상태 패스를 마치면 같은 메시지에 2패스가 붙는다 */
    @Test
    void thePassTwoOfASplitTurnIsAttachedToTheSameMessage() throws Exception {
        var dev = newDeveloper();
        String id = newGame(dev);
        gemini.answer("서사만");
        var res = as(dev, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "입력", "stage", "narrative"))).andExpect(status().isOk()).andReturn();
        int seq = json.readTree(res.getResponse().getContentAsString()).get("appended").get(1).get("seq").asInt();
        assertThat(prompts(dev, id, seq).get("passes")).hasSize(1);

        gemini.answer(STATUS);
        as(dev, post("/api/game/sessions/" + id + "/status")).andExpect(status().isOk());
        assertThat(prompts(dev, id, seq).get("passes")).hasSize(2);
    }
}
