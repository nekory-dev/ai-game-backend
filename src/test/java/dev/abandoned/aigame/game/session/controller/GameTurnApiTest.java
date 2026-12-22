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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 스크립트된 모델 응답으로 HTTP API 의 한 턴 전체를 검증. 브라우저가 보내는 값은 플레이어 입력뿐이어야 함. */
@Import(FakeGeminiConfig.class)
class GameTurnApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private static final List<String> FORBIDDEN = LeakScanner.forbiddenForNoa(new ClasspathGameData());

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);

    @BeforeEach
    void reset() { gemini.reset(); }

    /** [1] 상태 모델 응답 JSON 생성 (관계는 id:호감도 형식) */
    private static String statusJson(int vitality, String... relationships) {
        StringBuilder rels = new StringBuilder();
        for (String r : relationships) {
            String[] p = r.split(":");
            String name = switch (p[0]) { case "noa" -> "Noa"; case "rowan" -> "Rowan"; case "echo" -> "Echo"; default -> p[0]; };
            rels.append(rels.isEmpty() ? "" : ",").append("{\"targetId\":\"").append(p[0]).append("\",\"targetName\":\"").append(name)
                    .append("\",\"affinity\":").append(p[1]).append("}");
        }
        return "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":" + vitality + ",\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
                + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[" + rels + "],\"narrativeLog\":[\"한 줄 기록\"],\"npcMemory\":[]}";
    }

    /** [2] 서사 응답과 상태 응답을 순서대로 큐에 등록 */
    private void queueTurn(String narrative, String status) {
        gemini.answer(narrative);
        gemini.answer(status);
    }

    /** [3] Alex 프리셋으로 새 게임 생성 (201), sessionId 반환 */
    private String newGame(Session s) throws Exception {
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    private ResultActions play(Session s, String id, String message) throws Exception {
        return as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", message)));
    }

    /** [4] 턴 진행 (200 기대) 후 응답 JSON 반환 */
    private JsonNode playOk(Session s, String id, String message) throws Exception {
        var res = play(s, id, message).andExpect(status().isOk()).andReturn();
        return json.readTree(res.getResponse().getContentAsString());
    }

    /** 상태 패스 요청 여부: 두 패스가 같은 모델을 쓰므로 구조화 출력 스키마(responseSchema)로 구분 */
    private static boolean isStatusCall(FakeGeminiGateway.Call c) {
        return c.config() != null && c.config().has("responseSchema");
    }

    /** [5] 스토리 패스(상태 패스 제외)에 대한 마지막 요청 조회 */
    private FakeGeminiGateway.Call lastStoryCall() {
        List<FakeGeminiGateway.Call> story = gemini.calls().stream().filter(c -> !isStatusCall(c)).toList();
        return story.get(story.size() - 1);
    }

    /** [6] 스토리 모델이 받은 마지막 메시지 이전의 대화 기록 문자열 */
    private String historyOf(FakeGeminiGateway.Call call) {
        var contents = call.contents();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < contents.size() - 1; i++) sb.append(contents.get(i).toString());
        return sb.toString();
    }

    /** [7] 스토리 요청의 마지막 메시지(플레이어 입력 포함 동적 프롬프트) 문자열 */
    private String finalMessageOf(FakeGeminiGateway.Call call) {
        var contents = call.contents();
        return contents.get(contents.size() - 1).toString();
    }

    /** [8] 백그라운드 작업 조건 충족 대기 (최대 5초, 초과 시 AssertionError) */
    private static void waitFor(BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out waiting for a background task");
            Thread.sleep(25);
        }
    }

    /** [9] 한 턴이 서사, 상태 두 패스를 모두 실행하고 이야기를 저장하는지 검증 */
    @Test
    void aTurnRunsBothPassesAndStoresTheStory() throws Exception {
        var u = newDeveloper();
        String id = newGame(u);
        queueTurn("문이 열렸다. 차가운 복도가 이어진다.", statusJson(100));

        JsonNode turn = playOk(u, id, "문을 연다");
        assertThat(turn.get("turnNo").asInt()).isEqualTo(1);
        assertThat(turn.get("appended")).hasSize(2);
        assertThat(turn.get("appended").get(0).get("role").stringValue()).isEqualTo("user");
        assertThat(turn.get("appended").get(0).get("content").stringValue()).isEqualTo("문을 연다");
        JsonNode model = turn.get("appended").get(1);
        assertThat(model.get("content").stringValue()).startsWith("문이 열렸다.").doesNotContain("CHARACTER REGISTRY");   // 상태 블록은 본문과 분리되어 구조화됨
        assertThat(model.get("statusBlock").get("registry").size()).isGreaterThan(0);
        assertThat(model.get("statusBlock").get("neuralLink").has("vitality")).isTrue();
        assertThat(model.get("thinking")).isNotNull();
        assertThat(model.get("usage").get("pass1")).isNotNull();
        assertThat(model.get("usage").get("pass2")).isNotNull();
        assertThat(turn.get("flags").get("pass2Failed").booleanValue()).isFalse();
        assertThat(turn.get("status").get("narrativeLog")).hasSize(1);

        as(u, get("/api/game/sessions/" + id)).andExpect(jsonPath("$.messages", hasSize(3))).andExpect(jsonPath("$.turnNo").value(1));
        assertThat(gemini.calls().stream().filter(GameTurnApiTest::isStatusCall).count()).as("status pass uses the status model").isGreaterThanOrEqualTo(1);
    }

    /** 토큰 사용량(usage)은 개발자 도구용이라 일반 사용자 응답에는 없고, 관리자 계정에게만 내려간다 */
    @Test
    void usageIsOnlyForDevelopers() throws Exception {
        var player = newUser();
        String id = newGame(player);
        queueTurn("문이 열렸다.", statusJson(100));
        JsonNode turn = playOk(player, id, "문을 연다");
        assertThat(turn.get("appended").get(1).has("usage")).isFalse();
        for (JsonNode m : json.readTree(as(player, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString()).get("messages")) {
            assertThat(m.has("usage")).isFalse();
        }

        var developer = newDeveloper();
        String devId = newGame(developer);
        queueTurn("문이 열렸다.", statusJson(100));
        JsonNode devTurn = playOk(developer, devId, "문을 연다");
        assertThat(devTurn.get("appended").get(1).get("usage").get("pass1")).isNotNull();
    }

    /** [10] 서사 단계만 먼저 응답 후 상태 단계로 턴을 마무리, 그 사이 새 턴은 409 검증 */
    @Test
    void theStoryCanBeReadBeforeTheStatusPassAndTheTurnIsFinishedAfterwards() throws Exception {
        var u = newDeveloper();
        String id = newGame(u);
        gemini.answer("문이 열렸다. 복도 끝에서 Noa가 나타났다.");

        // 1패스만 실행: 서사는 있고 서버에서는 턴이 열린 상태
        var res = as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "문을 연다", "stage", "narrative"))).andExpect(status().isOk()).andReturn();
        JsonNode first = json.readTree(res.getResponse().getContentAsString());
        assertThat(first.get("turnNo").asInt()).isZero();
        assertThat(first.get("flags").get("pass2Failed").booleanValue()).isTrue();             // 상태 미완료
        assertThat(first.get("flags").get("pass2Pending").booleanValue()).as("not tried yet, not failed").isTrue();
        assertThat(first.get("appended")).hasSize(2);
        assertThat(first.get("appended").get(1).get("content").stringValue()).startsWith("문이 열렸다.").doesNotContain("CHARACTER REGISTRY");
        LeakScanner.assertNoLeak(res.getResponse().getContentAsString(), FORBIDDEN);
        assertThat(gemini.calls().stream().filter(GameTurnApiTest::isStatusCall).count()).as("no status call yet").isZero();

        // 열려 있는 동안 새 턴은 거부, 재조회 시 같은 미완료 턴 표시
        play(u, id, "서두르지 말고").andExpect(status().isConflict());
        as(u, get("/api/game/sessions/" + id)).andExpect(jsonPath("$.flags.pass2Failed").value(true)).andExpect(jsonPath("$.flags.pass2Pending").value(true)).andExpect(jsonPath("$.messages", hasSize(3)));

        gemini.answer(statusJson(100, "noa:120"));
        var done = as(u, post("/api/game/sessions/" + id + "/status")).andExpect(status().isOk()).andReturn();
        JsonNode second = json.readTree(done.getResponse().getContentAsString());
        assertThat(second.get("turnNo").asInt()).isEqualTo(1);
        assertThat(second.get("flags").get("pass2Failed").booleanValue()).isFalse();
        assertThat(second.get("flags").get("pass2Pending").booleanValue()).isFalse();
        assertThat(second.get("appended")).hasSize(1);                                         // 같은 메시지에 상태 블록이 추가됨
        assertThat(second.get("appended").get(0).get("content").stringValue()).doesNotContain("CHARACTER REGISTRY");
        assertThat(second.get("appended").get(0).get("statusBlock").get("registry").size()).isGreaterThan(0);
        assertThat(second.get("appended").get(0).get("usage").get("pass2")).isNotNull();
        LeakScanner.assertNoLeak(done.getResponse().getContentAsString(), FORBIDDEN);
        as(u, get("/api/game/sessions/" + id)).andExpect(jsonPath("$.messages", hasSize(3)));
        // 열린 턴이 없는데 다시 요청해도(다른 기기가 먼저 끝냄, 응답 유실) 오류가 아니라 현재 상태를 돌려주고 모델은 부르지 않는다
        long statusCalls = gemini.calls().stream().filter(GameTurnApiTest::isStatusCall).count();
        as(u, post("/api/game/sessions/" + id + "/status")).andExpect(status().isOk()).andExpect(jsonPath("$.flags.pass2Failed").value(false))
                .andExpect(jsonPath("$.turnNo").value(1)).andExpect(jsonPath("$.appended", hasSize(1)));
        assertThat(gemini.calls().stream().filter(GameTurnApiTest::isStatusCall).count()).isEqualTo(statusCalls);
    }

    /** [11] 서사 단계 이후 상태 패스 실패 시 턴이 열린 채 재시도 가능 검증 */
    @Test
    void aStatusPassThatFailsAfterTheStoryStageStaysOpenForRetry() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.answer("서사입니다.");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "입력", "stage", "narrative"))).andExpect(status().isOk());

        gemini.answer("not json");
        as(u, post("/api/game/sessions/" + id + "/status")).andExpect(status().isOk()).andExpect(jsonPath("$.flags.pass2Failed").value(true))
                .andExpect(jsonPath("$.flags.pass2Pending").value(false));            // 시도 후 실패: 실제 실패 상태
        gemini.answer(statusJson(100));
        as(u, post("/api/game/sessions/" + id + "/retry-status")).andExpect(status().isOk()).andExpect(jsonPath("$.flags.pass2Failed").value(false));
    }

    /** [12] 브라우저가 게임 상태를 지정할 수 없고 서버 상태로만 모델 요청이 만들어지는지 검증 */
    @Test
    void theBrowserCannotChooseTheGameStateOnlyItsOwnWords() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("서사", statusJson(100));
        // 위조 클라이언트가 보낼 수 있는 추가 필드는 계약에 포함되지 않음
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "안녕",
                "seenMilestones", List.of("NOA_NAME_REVEALED"), "currentStatus", Map.of("relationships", List.of(Map.of("targetId", "noa", "affinity", 1000)))))).andExpect(status().isOk())
                .andExpect(jsonPath("$.gate.noaName").value(false));
        // 모델 요청은 본문이 아닌 서버 상태로 생성
        assertThat(lastStoryCall().contents().toString()).doesNotContain("NOA_NAME_REVEALED");
    }

    /** [13] 잠긴 Noa에 대한 모델 응답이 브라우저에 노출되지 않는지 검증 */
    @Test
    void whatTheModelSaysAboutALockedNoaNeverReachesTheBrowser() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("복도 끝에서 Noa가 나타났다. 그녀의 티어는 70이었다.",
                statusJson(100, "noa:120", "rowan:50").replace("\"npcs\":[]", "\"npcs\":[{\"name\":\"Noa\",\"age\":\"20세\",\"gender\":\"여성\",\"tier\":\"70\",\"specialty\":\"해커\",\"status\":\"정상\",\"action\":\"지켜본다\"}]"));

        var res = play(u, id, "앞으로 나아간다").andExpect(status().isOk()).andReturn();
        String body = res.getResponse().getContentAsString();
        LeakScanner.assertNoLeak(body, FORBIDDEN);
        JsonNode model = json.readTree(body).get("appended").get(1);
        assertThat(model.get("content").stringValue()).contains("{{NOA_NAME}}가 나타났다.");
        // 서사 아래 상태 블록: 레지스트리의 Noa 행은 이름만이 아니라 줄 전체를 마스킹
        JsonNode noaRow = null;
        for (JsonNode row : model.get("statusBlock").get("registry")) if ("{{NOA_NAME}}".equals(row.get("name").stringValue())) noaRow = row;
        assertThat(noaRow).isNotNull();
        for (String f : List.of("age", "gender", "tier", "specialty")) assertThat(noaRow.get(f).stringValue()).isEqualTo("{{NOA_STATS}}");

        String view = as(u, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString();
        LeakScanner.assertNoLeak(view, FORBIDDEN);
        assertThat(view).contains("{{NOA_NAME}}");
        // 실제 텍스트는 서버에 있음: 모델에는 원문 그대로 전달
        assertThat(gemini.calls()).isNotEmpty();
    }

    /** [14] 해금 발생 시 gateChanged 플래그로 클라이언트가 전체 뷰를 다시 읽는지 검증 */
    @Test
    void anUnlockMakesTheClientReadTheWholeViewAgain() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("복도 끝에서 Noa가 나타났다.", statusJson(100, "noa:120"));
        assertThat(playOk(u, id, "간다").get("gateChanged").booleanValue()).isFalse();

        // 스토리가 이름을 공개하면 서버가 호감도를 보정하고 플래그를 세움, 이전 메시지도 다르게 표시됨
        queueTurn("그녀가 이름을 밝혔다. [ IDENTITY_REVEALED : NOA_NAME ]", statusJson(100, "noa:150"));
        JsonNode turn = playOk(u, id, "이름을 묻는다");
        assertThat(turn.get("gateChanged").booleanValue()).isTrue();
        assertThat(turn.get("gate").get("noaName").booleanValue()).isTrue();

        String view = as(u, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString();
        assertThat(view).contains("Noa가 나타났다").doesNotContain("{{NOA_NAME}}가 나타났다");
    }

    /** [15] 모델 호출 실패 시 두 메시지를 오류로 남기고 이후 모델 기록에서는 제외 검증 */
    @Test
    void aFailedModelCallKeepsBothMessagesAsErrorsAndTheStoryHistoryClean() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.fail(403, "forbidden detail that must not reach the player");

        JsonNode failed = playOk(u, id, "실패할 입력");
        assertThat(failed.get("turnError").get("code").stringValue()).isEqualTo("GEMINI_AUTH");
        assertThat(failed.get("turnError").get("message").stringValue()).doesNotContain("forbidden detail");
        assertThat(failed.get("appended")).hasSize(2);
        assertThat(failed.get("appended").get(0).get("isError").booleanValue()).isTrue();
        assertThat(failed.get("turnNo").asInt()).isZero();

        queueTurn("이번엔 성공", statusJson(100));
        playOk(u, id, "다시 입력");
        // 실패한 메시지 쌍은 모델이 보는 기록에서 제외
        String history = historyOf(lastStoryCall());
        assertThat(history).doesNotContain("실패할 입력").doesNotContain("CRITICAL ERROR");
        as(u, get("/api/game/sessions/" + id)).andExpect(jsonPath("$.messages", hasSize(5)));
    }

    /** [16] 다음 턴의 기록에 이전 턴이 상태 블록 없이, 생각(thinking)과 함께 포함되는지 검증 */
    @Test
    void theNextTurnSeesThePreviousOneWithoutItsStatusBlock() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.answerThinking("첫 번째 생각입니다.", "첫 번째 서사입니다.");
        gemini.answer(statusJson(100));
        playOk(u, id, "첫 입력");
        queueTurn("두 번째 서사입니다.", statusJson(100));
        playOk(u, id, "둘째 입력");

        String history = historyOf(lastStoryCall());
        assertThat(history).contains("첫 입력").contains("첫 번째 서사입니다.").contains("<think>\\n첫 번째 생각입니다.\\n</think>").doesNotContain("CHARACTER REGISTRY");   // 개행은 JSON 이스케이프된 상태
    }

    /** [17] 상태 패스 실패 시 재시도 또는 건너뛰기 가능, 그동안 새 턴은 409 검증 */
    @Test
    void aStatusPassThatFailsCanBeRetriedOrSkipped() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("서사만 생성됨", "this is not json");
        JsonNode failed = playOk(u, id, "입력");
        assertThat(failed.get("flags").get("pass2Failed").booleanValue()).isTrue();
        assertThat(failed.get("flags").get("pass2Pending").booleanValue()).as("both passes ran in one request: failed, not pending").isFalse();
        assertThat(failed.get("turnNo").asInt()).isZero();

        // 상태 단계가 열려 있는 동안 이야기 진행 불가
        play(u, id, "다음 입력").andExpect(status().isConflict());

        gemini.answer(statusJson(90));
        as(u, post("/api/game/sessions/" + id + "/retry-status")).andExpect(status().isOk())
                .andExpect(jsonPath("$.flags.pass2Failed").value(false)).andExpect(jsonPath("$.turnNo").value(1))
                .andExpect(jsonPath("$.status.vitality").value(90))
                .andExpect(jsonPath("$.appended[0].statusBlock.registry").isNotEmpty());
        as(u, post("/api/game/sessions/" + id + "/retry-status")).andExpect(status().isOk())   // 이미 끝난 턴의 재시도는 현재 상태 반환 (멱등)
                .andExpect(jsonPath("$.flags.pass2Failed").value(false)).andExpect(jsonPath("$.turnNo").value(1));

        // 건너뛰기도 동일하게 검증
        queueTurn("또 다른 서사", "still not json");
        playOk(u, id, "입력 2");
        as(u, post("/api/game/sessions/" + id + "/skip-status")).andExpect(status().isOk()).andExpect(jsonPath("$.flags.pass2Failed").value(false));
        queueTurn("서사 3", statusJson(100));
        playOk(u, id, "입력 3");
    }

    /** [18] 게임당 동시에 한 턴만 실행 (동시 요청 409) 검증 */
    @Test
    void onlyOneTurnRunsAtATimePerGame() throws Exception {
        var u = newUser();
        String id = newGame(u);
        CountDownLatch inModel = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        gemini.answerWith(call -> {
            inModel.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeGeminiGateway.text("느린 서사");
        });
        gemini.answer(statusJson(100));

        Thread first = new Thread(() -> {
            try { play(u, id, "느린 입력").andExpect(status().isOk()); } catch (Exception e) { throw new AssertionError(e); }
        });
        first.start();
        assertThat(inModel.await(5, TimeUnit.SECONDS)).isTrue();
        play(u, id, "동시에 보낸 입력").andExpect(status().isConflict());
        release.countDown();
        first.join(10_000);
        as(u, get("/api/game/sessions/" + id)).andExpect(jsonPath("$.messages", hasSize(3)));
    }

    /** [19] 입력 검증(빈 값, 6000자 초과, 본문 누락 400)과 타인 게임 접근 차단 검증 */
    @Test
    void inputIsValidatedAndOtherPlayersGamesAreOffLimits() throws Exception {
        var u = newUser();
        String id = newGame(u);
        play(u, id, "   ").andExpect(status().isBadRequest());
        play(u, id, "x".repeat(6001)).andExpect(status().isBadRequest());
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), "{}")).andExpect(status().isBadRequest());
        play(newUser(), id, "남의 게임").andExpect(status().isNotFound());
        as(newUser(), post("/api/game/sessions/" + id + "/skip-status")).andExpect(status().isNotFound());
        mvc.perform(jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "x"))).andExpect(status().isUnauthorized());
    }

    /** [20] 호감도 1000 도달 시 계정 전체 이스터에그 해금, 팝업은 1회만 노출 검증 */
    @Test
    void reachingAffinity1000UnlocksTheEasterEggForTheWholeAccountAndShowsPopupsOnce() throws Exception {
        var u = newUser();
        String id = newGame(u);
        // Victor 사망 전까지 Rowan 호감도는 300 미만으로 제한, 스토리 태그로 제한 해제
        queueTurn("Rowan가 다가온다. [ TARGET_DECEASED : ROWAN_LOVER ]", statusJson(100, "rowan:350"));
        JsonNode turn = playOk(u, id, "Rowan를 본다");
        assertThat(turn.get("popups")).hasSize(2);                       // 150, 300 동시에 순서대로
        assertThat(turn.get("popups").get(0).get("source").stringValue()).isEqualTo("ROWAN");
        assertThat(turn.get("flags").get("isRowanEasterEggUnlocked").booleanValue()).isFalse();

        queueTurn("Rowan가 속삭인다.", statusJson(100, "rowan:350"));
        assertThat(playOk(u, id, "듣는다").get("popups")).isEmpty();      // 두 번 노출 금지

        queueTurn("Rowan의 눈빛이 변한다.", statusJson(100, "rowan:1000"));
        JsonNode top = playOk(u, id, "손을 잡는다");
        assertThat(top.get("flags").get("isRowanEasterEggUnlocked").booleanValue()).isTrue();
        // 해금은 계정 단위: 두 번째 게임에도 적용
        var second = as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).get("flags").get("isRowanEasterEggUnlocked").booleanValue()).isTrue();
    }

    /** [21] 스토리의 Rowan 프로토콜로 에그 활성화, Noa 입력 검열(모델 호출 없음)과 다음 턴 SYSTEM_NOTE 1회 전달 검증 */
    @Test
    void theRowanProtocolInTheStoryTurnsTheEasterEggOnAndCensorsNoa() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("화면이 붉게 변한다. SYSTEM OVERRIDE : RW.X. PROTOCOL INITIATED", statusJson(100, "rowan:900"));
        JsonNode on = playOk(u, id, "버튼을 누른다");
        assertThat(on.get("flags").get("isRowanEasterEggActive").booleanValue()).isTrue();
        assertThat(on.get("events").get(0).get("type").stringValue()).isEqualTo("TRANSITION");
        assertThat(on.get("events").get(0).get("target").stringValue()).isEqualTo("ROWAN");

        int callsBefore = gemini.calls().size();
        JsonNode blocked = playOk(u, id, "Noa는 어디 있어?");
        assertThat(blocked.get("appended").get(1).get("content").stringValue()).contains("차단된 키워드");
        assertThat(gemini.calls().size()).as("no model call for a censored input").isEqualTo(callsBefore);

        queueTurn("Rowan가 화를 낸다.", statusJson(100, "rowan:900"));
        playOk(u, id, "미안해");
        assertThat(finalMessageOf(lastStoryCall())).contains("SYSTEM_NOTE");     // Rowan의 분노가 다음 서사 패스에 전달됨
        queueTurn("평온", statusJson(100, "rowan:900"));
        playOk(u, id, "다음");
        assertThat(finalMessageOf(lastStoryCall())).doesNotContain("SYSTEM_NOTE");
    }

    /** [22] 단기 기록에서 밀려난 이야기가 장기 기억에서 다시 검색되는지 검증 */
    @Test
    void theStoryIsRememberedAndFoundAgainWhenItLeavesTheShortTermHistory() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("복도에서 은색 열쇠를 발견했다.", statusJson(100));
        playOk(u, id, "복도를 살핀다");
        waitFor(() -> {
            try {
                return json.readTree(as(u, get("/api/vectors?gameId=" + id)).andReturn().getResponse().getContentAsString()).get("records").size() == 1;
            } catch (Exception e) { return false; }
        });
        // 6턴 더 진행하면 첫 턴이 12개 메시지 기록 범위 밖으로 밀려남
        for (int i = 0; i < 6; i++) {
            queueTurn("다음 이야기 " + i, statusJson(100));
            playOk(u, id, "계속 " + i);
        }
        queueTurn("일곱 번째 이후", statusJson(100));
        playOk(u, id, "열쇠 이야기");
        assertThat(finalMessageOf(lastStoryCall())).contains("신경망 복구 데이터").contains("은색 열쇠를 발견했다");
    }

    /** [22-1] 장기 기억에는 상태 블록이 들어가지 않고, 개발자 모니터에는 주입된 기억의 점수와 미리보기가 내려가는지 검증 */
    @Test
    void storedMemoriesCarryNoStatusBlockAndTheDeveloperSeesWhatWasInjected() throws Exception {
        var u = newDeveloper();
        String id = newGame(u);
        queueTurn("복도에서 은색 열쇠를 발견했다.", statusJson(100));
        JsonNode first = playOk(u, id, "복도를 살핀다");
        assertThat(first.get("appended").get(1).get("statusBlock").get("registry").size()).isGreaterThan(0);   // 턴 응답에는 상태 블록이 있음 (기억 저장 때만 제거)
        waitFor(() -> {
            try {
                return json.readTree(as(u, get("/api/vectors?gameId=" + id)).andReturn().getResponse().getContentAsString()).get("records").size() == 1;
            } catch (Exception e) { return false; }
        });
        String stored = json.readTree(as(u, get("/api/vectors?gameId=" + id)).andReturn().getResponse().getContentAsString())
                .get("records").get(0).get("content").stringValue();
        assertThat(stored).startsWith("[USER] 복도를 살핀다\n[MODEL] 복도에서 은색 열쇠를 발견했다.")
                .doesNotContain("NEURAL LINK STATUS").doesNotContain("CHARACTER REGISTRY");

        for (int i = 0; i < 6; i++) {
            queueTurn("다음 이야기 " + i, statusJson(100));
            playOk(u, id, "계속 " + i);
        }
        queueTurn("일곱 번째 이후", statusJson(100));
        JsonNode last = playOk(u, id, "열쇠 이야기");
        JsonNode usage = last.get("appended").get(1).get("usage");
        assertThat(usage.get("memoryHits")).hasSize(1);
        assertThat(usage.get("memoryHits").get(0).get("preview").stringValue()).contains("복도를 살핀다");
        assertThat(usage.get("memoryHits").get(0).get("score").asDouble()).isGreaterThan(0.99);
        assertThat(usage.get("compressedMemoriesCount").asInt()).isZero();
        // 짧은 입력도 직전 본문을 붙이지 않고 입력만으로 검색
        assertThat(gemini.embedded()).contains("[USER] 열쇠 이야기");
    }

    /** [22-2] 임베딩(검색 질의와 저장) 비용이 usage_log 에 기록되고 개발자 모니터 값과 합계에 반영되는지 검증 */
    @Test
    void embeddingCostsAreRecordedAndShownToTheDeveloper() throws Exception {
        var u = newDeveloper();
        String id = newGame(u);
        queueTurn("복도에서 은색 열쇠를 발견했다.", statusJson(100));
        JsonNode usage = playOk(u, id, "복도를 살핀다").get("appended").get(1).get("usage");

        JsonNode emb = usage.get("embedding");
        assertThat(emb.get("model").stringValue()).isEqualTo("gemini-embedding-2-preview");
        assertThat(emb.get("queryTokens").asInt()).isEqualTo((int) Math.ceil("[USER] 복도를 살핀다".length() / 1.5));
        assertThat(emb.get("saveTokens").asInt()).isGreaterThan(0);
        assertThat(emb.get("costKrw").asDouble()).isGreaterThanOrEqualTo(0);
        double sum = usage.get("pass1").get("costKrw").asDouble() + usage.get("pass2").get("costKrw").asDouble() + emb.get("costKrw").asDouble();
        assertThat(usage.get("totalCostKrw").asDouble()).isBetween(sum - 0.15, sum + 0.15);   // 합계에 임베딩 포함 (각 항목이 소수 첫째 자리 반올림)

        waitFor(() -> jdbc.queryForObject("select count(*) from usage_log where session_id = ? and pass_no = 5", Integer.class, id) == 2);
        for (var row : jdbc.queryForList("select prompt_tokens, cost_micro_usd, model from usage_log where session_id = ? and pass_no = 5", id)) {
            assertThat(row.get("model")).isEqualTo("gemini-embedding-2-preview");
            assertThat(((Number) row.get("cost_micro_usd")).longValue()).isEqualTo(Math.round(((Number) row.get("prompt_tokens")).intValue() * 0.20));
        }
        int recordedTokens = jdbc.queryForObject("select sum(prompt_tokens) from usage_log where session_id = ? and pass_no = 5", Integer.class, id);
        assertThat(recordedTokens).isEqualTo(emb.get("queryTokens").asInt() + emb.get("saveTokens").asInt());   // 모니터 추정치와 기록값이 같은 식
    }

    /** [23] 오래된 로그가 백그라운드에서 압축 요약으로 이동하는지 검증 */
    @Test
    void oldLogsAreCompressedInTheBackground() throws Exception {
        var u = newUser();
        String id = newGame(u);
        // 상태 응답 하나에 로그 20줄로 압축 배치 크기 도달
        StringBuilder logs = new StringBuilder();
        for (int i = 0; i < 20; i++) logs.append(i == 0 ? "" : ",").append("\"기록 ").append(i).append("\"");
        String status = statusJson(100).replace("\"narrativeLog\":[\"한 줄 기록\"]", "\"narrativeLog\":[" + logs + "]");
        queueTurn("서사", status);
        gemini.answer("압축된 요약입니다.");                                   // 압축 호출에 대한 응답

        JsonNode turn = playOk(u, id, "입력");
        assertThat(turn.get("status").get("narrativeLog")).isEmpty();        // 배치가 실시간 로그에서 빠짐
        waitFor(() -> {
            try {
                JsonNode view = json.readTree(as(u, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString());
                return view.get("status").has("compressedMemories") && view.get("status").get("compressedMemories").size() == 1;
            } catch (Exception e) { return false; }
        });
        JsonNode view = json.readTree(as(u, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString());
        assertThat(view.get("status").get("compressedMemories").get(0).stringValue()).isEqualTo("압축된 요약입니다.");
    }

    /** [23-1] 로그 20줄이 담긴 상태 응답 생성 */
    private static String statusWith20Logs() {
        StringBuilder logs = new StringBuilder();
        for (int i = 0; i < 20; i++) logs.append(i == 0 ? "" : ",").append("\"기록 ").append(i).append("\"");
        return statusJson(100).replace("\"narrativeLog\":[\"한 줄 기록\"]", "\"narrativeLog\":[" + logs + "]");
    }

    /** [23-2] 게임 상태 조회 (status 노드) */
    private JsonNode statusOf(Session u, String id) throws Exception {
        return json.readTree(as(u, get("/api/game/sessions/" + id)).andReturn().getResponse().getContentAsString()).get("status");
    }

    /** [23-3] 압축 기억을 DB 상태에 직접 심기 (테스트 준비용) */
    private void seedCompressed(String id, String... memories) throws Exception {
        tools.jackson.databind.node.ObjectNode state = (tools.jackson.databind.node.ObjectNode) json.readTree(
                jdbc.queryForObject("select state from game_session where id = ?", String.class, id));
        tools.jackson.databind.node.ArrayNode arr = ((tools.jackson.databind.node.ObjectNode) state.get("status")).putArray("compressedMemories");
        for (String m : memories) arr.add(m);
        jdbc.update("update game_session set state = ? where id = ?", json.writeValueAsString(state), id);
    }

    /** [23-4] 요약이 비어 있으면 실패 문구를 기억으로 저장하지 않고 원본 로그 20줄을 되돌리는지 검증 */
    @Test
    void anEmptyCompressionPutsTheLogsBackInsteadOfStoringAFailureNote() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("서사", statusWith20Logs());
        gemini.answer("");                                                   // 빈 요약
        playOk(u, id, "입력");
        waitFor(() -> {
            try { return statusOf(u, id).get("narrativeLog").size() == 20; } catch (Exception e) { return false; }
        });
        JsonNode status = statusOf(u, id);
        assertThat(status.get("narrativeLog").get(0).stringValue()).isEqualTo("기록 0");
        assertThat(jdbc.queryForObject("select count(*) from usage_log where session_id = ? and pass_no = 3", Integer.class, id)).isEqualTo(1);   // 빈 응답이어도 나간 호출 비용은 기록
        assertThat(status.has("compressedMemories") ? status.get("compressedMemories").size() : 0).isZero();
    }

    /** [23-5] 요약 호출이 오류로 실패해도 원본 로그 20줄을 되돌리는지 검증 */
    @Test
    void aFailedCompressionCallPutsTheLogsBack() throws Exception {
        var u = newUser();
        String id = newGame(u);
        queueTurn("서사", statusWith20Logs());
        gemini.fail(400, "잘못된 요청");
        playOk(u, id, "입력");
        waitFor(() -> {
            try { return statusOf(u, id).get("narrativeLog").size() == 20; } catch (Exception e) { return false; }
        });
        assertThat(statusOf(u, id).get("narrativeLog").get(19).stringValue()).isEqualTo("기록 19");
    }

    /** [23-6] 압축 기억이 상한(4건)을 넘으면 가장 오래된 2건이 병합되어 4건으로 유지되는지 검증 */
    @Test
    void compressedMemoriesAreMergedOnceThereAreMoreThanFour() throws Exception {
        var u = newUser();
        String id = newGame(u);
        seedCompressed(id, "요약 A", "요약 B", "요약 C", "요약 D");
        queueTurn("서사", statusWith20Logs());
        gemini.answer("새 요약 E");                                           // 압축 응답
        gemini.answer("병합된 줄거리");                                        // 병합 응답
        playOk(u, id, "입력");
        waitFor(() -> {
            try { JsonNode c = statusOf(u, id).get("compressedMemories"); return c.size() == 4 && c.get(0).stringValue().equals("병합된 줄거리"); } catch (Exception e) { return false; }
        });
        JsonNode memories = statusOf(u, id).get("compressedMemories");
        assertThat(List.of(memories.get(0).stringValue(), memories.get(1).stringValue(), memories.get(2).stringValue(), memories.get(3).stringValue()))
                .containsExactly("병합된 줄거리", "요약 C", "요약 D", "새 요약 E");
        assertThat(jdbc.queryForObject("select count(*) from usage_log where session_id = ? and pass_no = 3", Integer.class, id)).isEqualTo(1);   // 압축 요약 비용
        assertThat(jdbc.queryForObject("select count(*) from usage_log where session_id = ? and pass_no = 4", Integer.class, id)).isEqualTo(1);   // 병합 비용
        String mergePrompt = gemini.calls().get(gemini.calls().size() - 1).contents().toString();
        assertThat(mergePrompt).contains("요약 A").contains("요약 B").doesNotContain("요약 C");
    }

    /** [23-7] 병합이 실패하면 압축 기억을 그대로 두는지 검증 (다음 압축 때 다시 시도) */
    @Test
    void aFailedMergeLeavesTheMemoriesAsTheyAre() throws Exception {
        var u = newUser();
        String id = newGame(u);
        seedCompressed(id, "요약 A", "요약 B", "요약 C", "요약 D");
        queueTurn("서사", statusWith20Logs());
        gemini.answer("새 요약 E");
        gemini.answer("");                                                   // 빈 병합 응답
        playOk(u, id, "입력");
        waitFor(() -> {
            try { return statusOf(u, id).get("compressedMemories").size() == 5 && gemini.calls().size() >= 3; } catch (Exception e) { return false; }
        });
        Thread.sleep(300);                                                   // 병합 실패가 반영될 시간
        JsonNode memories = statusOf(u, id).get("compressedMemories");
        assertThat(memories).hasSize(5);
        assertThat(memories.get(0).stringValue()).isEqualTo("요약 A");
        assertThat(memories.get(4).stringValue()).isEqualTo("새 요약 E");
    }
}
