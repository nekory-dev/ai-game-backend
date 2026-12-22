package dev.abandoned.aigame.game.session.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.game.session.support.SessionGuard;
import dev.abandoned.aigame.ui.UiTextService;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import dev.abandoned.aigame.view.LeakScanner;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 저장 슬롯, 자동 저장(되감기), 현재 게임, 계정 진행도, 인물 도구(추가, 승격, 삭제) API 검증. */
@Import(FakeGeminiConfig.class)
class GameSlotsApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired SessionGuard guard;
    @Autowired GameSessionRepository sessionRepo;
    @Autowired UiTextService uiTexts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private static final List<String> FORBIDDEN = LeakScanner.forbiddenForNoa(new ClasspathGameData());

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);

    @BeforeEach
    void reset() { gemini.reset(); }

    /** [1] 상태 모델 응답 JSON 생성 (NPC JSON 과 id:호감도 관계 지정) */
    private static String statusJson(String npcsJson, String... relationships) {
        StringBuilder rels = new StringBuilder();
        for (String r : relationships) {
            String[] p = r.split(":");
            String name = switch (p[0]) { case "noa" -> "Noa"; case "rowan" -> "Rowan"; default -> p[0]; };
            rels.append(rels.isEmpty() ? "" : ",").append("{\"targetId\":\"").append(p[0]).append("\",\"targetName\":\"").append(name)
                    .append("\",\"affinity\":").append(p[1]).append("}");
        }
        return "{\"thinking\":\"x\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"survivalChance\":95,"
                + "\"cyberware\":\"기본\",\"npcs\":" + npcsJson + ",\"relationships\":[" + rels + "],\"narrativeLog\":[],\"npcMemory\":[]}";
    }

    /** [2] Alex 프리셋으로 새 게임 생성 (201), sessionId 반환 */
    private String newGame(Session s) throws Exception {
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    /** [3] 서사, 상태 응답을 큐에 넣고 한 턴 진행 (200 기대), 응답 JSON 반환 */
    private JsonNode playOk(Session s, String id, String message, String narrative, String status) throws Exception {
        gemini.answer(narrative);
        gemini.answer(status);
        var res = as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", message))).andExpect(status().isOk()).andReturn();
        return json.readTree(res.getResponse().getContentAsString());
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private JsonNode view(Session s, String id) throws Exception {
        return body(as(s, get("/api/game/sessions/" + id)));
    }

    /** [4] 백그라운드 작업 조건 충족 대기 (최대 5초, 초과 시 AssertionError) */
    private static void waitFor(BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out waiting for a background task");
            Thread.sleep(25);
        }
    }

    /** [5] 게임의 벡터 기억 레코드 수 조회 */
    private int vectorCount(Session s, String gameId) throws Exception {
        return body(as(s, get("/api/vectors?gameId=" + gameId))).get("records").size();
    }

    /** [6] 슬롯 목록에서 해당 번호의 미리보기 조회 (없으면 null) */
    private JsonNode slotPreview(Session s, int slot) throws Exception {
        for (JsonNode p : body(as(s, get("/api/game/slots")).andExpect(status().isOk()))) if (p.get("slot").asInt() == slot) return p;
        return null;
    }

    private static final String NO_NPCS = "[]";

    /** [7] 슬롯 저장 후 복사본으로 플레이: 불러오면 새 게임이 되고 기존 게임 삭제, 슬롯은 불변 검증 */
    @Test
    void aGameCanBeSavedToASlotAndPlayedFromACopy() throws Exception {
        var u = newUser();
        String id = newGame(u);
        playOk(u, id, "복도를 걷는다", "복도 끝에서 Noa가 나타났다.", statusJson(NO_NPCS, "noa:120"));
        waitFor(() -> { try { return vectorCount(u, id) == 1; } catch (Exception e) { return false; } });

        JsonNode saved = body(as(u, jsonBody(put("/api/game/slots/3"), Map.of("sessionId", id))).andExpect(status().isOk()));
        assertThat(saved.get("appended").get(0).get("content").stringValue()).contains("03");

        JsonNode preview = slotPreview(u, 3);
        assertThat(preview.get("profile").get("name").stringValue()).isEqualTo("Alex");
        assertThat(preview.get("status").get("tier").asInt()).isEqualTo(45);
        assertThat(preview.get("messages").get(0).get("content").stringValue()).contains("{{NOA_NAME}}");     // 다른 텍스트와 동일하게 마스킹
        LeakScanner.assertNoLeak(preview, FORBIDDEN);
        String slotSession = preview.get("sessionId").stringValue();

        // 저장본에는 저장 안내 메시지가 없고 플레이 중인 게임에만 있음
        assertThat(view(u, id).get("messages")).hasSize(4);
        assertThat(view(u, slotSession).get("messages")).hasSize(3);

        // 불러오기는 복사본으로 진행: 같은 이야기와 기억의 새 게임이 되고 이전 게임은 삭제됨
        JsonNode loaded = body(as(u, post("/api/game/slots/3/load")).andExpect(status().isOk()));
        String playing = loaded.get("sessionId").stringValue();
        assertThat(playing).isNotEqualTo(id).isNotEqualTo(slotSession);
        assertThat(loaded.get("messages")).hasSize(3);
        as(u, get("/api/game/sessions/" + id)).andExpect(status().isNotFound());
        assertThat(vectorCount(u, playing)).isEqualTo(1);

        // 복사본을 플레이해도 슬롯은 그대로
        playOk(u, playing, "계속 걷는다", "더 깊이 들어갔다.", statusJson(NO_NPCS, "noa:120"));
        assertThat(view(u, playing).get("messages")).hasSize(5);
        assertThat(view(u, slotSession).get("messages")).hasSize(3);
        assertThat(slotPreview(u, 3).get("messages").get(0).get("content").stringValue()).contains("{{NOA_NAME}}");
    }

    /** [7-1] 메시지 행 조회 (복사 비교용: 세션 ID 를 뺀 전체 열, 순번 순) */
    private List<Map<String, Object>> messageRows(String sessionId) {
        return jdbc.queryForList("select seq, role, content, thinking, status_thinking, status, usage_info, gate_json, is_error, created_at"
                + " from game_message where session_id = ? order by seq", sessionId);
    }

    /** [7-2] 슬롯 저장과 불러오기가 메시지의 모든 열을 그대로 복사한다 */
    @Test
    void savingAndLoadingCopyEveryMessageColumn() throws Exception {
        var u = newUser();
        // 시작 장면만 있는 새 게임: 저장 안내는 마지막 순번 + 1 로 들어가고 저장본에는 시작 장면만 있다
        String empty = newGame(u);
        JsonNode firstSave = body(as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", empty))).andExpect(status().isOk()));
        assertThat(firstSave.get("appended").get(0).get("seq").asInt()).isEqualTo(1);
        assertThat(messageRows(slotPreview(u, 1).get("sessionId").stringValue())).hasSize(1);

        String id = newGame(u);
        playOk(u, id, "복도를 걷는다", "복도 끝에서 Noa가 나타났다.", statusJson(NO_NPCS, "noa:120"));
        // 비어 있기 쉬운 열까지 모두 값이 있고 행마다 다르게 만들어 열이 빠지면 비교가 깨지게 한다
        jdbc.update("update game_message set thinking = concat('t', seq), status_thinking = concat('st', seq), usage_info = concat('{\"n\":', seq, '}'),"
                + " gate_json = concat('{\"g\":', seq, '}'), is_error = (seq = 1), created_at = 1700000000000 + seq where session_id = ?", id);
        List<Map<String, Object>> original = messageRows(id);
        assertThat(original).hasSizeGreaterThan(1);

        as(u, jsonBody(put("/api/game/slots/2"), Map.of("sessionId", id))).andExpect(status().isOk());
        String slotSession = slotPreview(u, 2).get("sessionId").stringValue();
        List<Map<String, Object>> slotRows = messageRows(slotSession);
        assertThat(slotRows).isEqualTo(original);          // 저장 안내는 원본에만 추가되므로 먼저 원본 목록과 비교

        String playing = body(as(u, post("/api/game/slots/2/load")).andExpect(status().isOk())).get("sessionId").stringValue();
        assertThat(messageRows(playing)).isEqualTo(original);

        // 열을 추가하면 GameMessageRepository.copyAll 의 열 목록도 같이 고쳐야 한다 (현재 session_id 포함 11개)
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = database() and table_name = 'game_message'", Integer.class))
                .isEqualTo(11);
    }

    /** [8] 재저장 시 슬롯 교체, 슬롯 직접 플레이와 슬롯을 저장 원본으로 쓰기는 409 검증 */
    @Test
    void savingAgainReplacesTheSlotAndSlotsCannotBePlayedDirectly() throws Exception {
        var u = newUser();
        String id = newGame(u);
        as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());
        String first = slotPreview(u, 1).get("sessionId").stringValue();
        playOk(u, id, "한 걸음", "서사", statusJson(NO_NPCS));
        as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());

        String second = slotPreview(u, 1).get("sessionId").stringValue();
        assertThat(second).isNotEqualTo(first);
        as(u, get("/api/game/sessions/" + first)).andExpect(status().isNotFound());
        assertThat(view(u, second).get("turnNo").asInt()).isEqualTo(1);

        as(u, jsonBody(post("/api/game/sessions/" + second + "/turn"), Map.of("message", "저장본을 직접 플레이"))).andExpect(status().isConflict());
        as(u, jsonBody(put("/api/game/slots/2"), Map.of("sessionId", second))).andExpect(status().isConflict());   // 슬롯은 저장 원본으로 사용 불가
    }

    /** [9] 슬롯 번호 범위와 소유권 검증 (잘못된 번호 400, 빈 슬롯과 타인 슬롯 404, 비로그인 401) */
    @Test
    void slotNumbersAndOwnershipAreChecked() throws Exception {
        var u = newUser();
        String id = newGame(u);
        for (int bad : new int[] {0, 11, -2}) {
            as(u, jsonBody(put("/api/game/slots/" + bad), Map.of("sessionId", id))).andExpect(status().isBadRequest());
        }
        as(u, post("/api/game/slots/4/load")).andExpect(status().isNotFound());                 // 빈 슬롯
        as(newUser(), jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isNotFound());

        as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());
        as(newUser(), post("/api/game/slots/1/load")).andExpect(status().isNotFound());           // 타인의 슬롯
        mvc.perform(get("/api/game/slots")).andExpect(status().isUnauthorized());
    }

    /** [10] 슬롯 삭제 시 이야기와 기억 함께 삭제, 중복 삭제 허용 검증 */
    @Test
    void deletingASlotRemovesItsStoryAndMemory() throws Exception {
        var u = newUser();
        String id = newGame(u);
        playOk(u, id, "입력", "서사입니다.", statusJson(NO_NPCS));
        waitFor(() -> { try { return vectorCount(u, id) == 1; } catch (Exception e) { return false; } });
        as(u, jsonBody(put("/api/game/slots/2"), Map.of("sessionId", id))).andExpect(status().isOk());
        String slotSession = slotPreview(u, 2).get("sessionId").stringValue();
        assertThat(vectorCount(u, slotSession)).isEqualTo(1);

        as(u, delete("/api/game/slots/2")).andExpect(status().isOk());
        assertThat(slotPreview(u, 2)).isNull();
        as(u, get("/api/game/sessions/" + slotSession)).andExpect(status().isNotFound());
        assertThat(vectorCount(u, slotSession)).isZero();
        as(u, delete("/api/game/slots/2")).andExpect(status().isOk());                          // 중복 삭제 허용
    }

    /** [10-1] 메시지에 저장하는 상태 스냅샷에는 누적 목록이 없고, 현재 상태와 되감기 뒤 상태에는 그대로 있다 */
    @Test
    void messageSnapshotsOmitTheCumulativeListsButTheCurrentStatusKeepsThem() throws Exception {
        var u = newUser();
        String id = newGame(u);
        playOk(u, id, "첫 입력", "첫 서사입니다.", statusJson(NO_NPCS, "noa:120"));
        waitFor(() -> { try { return vectorCount(u, id) == 1; } catch (Exception e) { return false; } });
        playOk(u, id, "둘째 입력", "둘째 서사입니다.", statusJson(NO_NPCS, "noa:130"));
        waitFor(() -> { try { return vectorCount(u, id) == 2; } catch (Exception e) { return false; } });

        List<String> snapshots = jdbc.queryForList("select status from game_message where session_id = ? and status is not null", String.class, id);
        assertThat(snapshots).isNotEmpty();
        for (String snap : snapshots) {
            JsonNode n = json.readTree(snap);
            for (String key : List.of("fullNarrativeLog", "compressedMemories", "allEncounteredNPCs", "liveCoreData")) assertThat(n.has(key)).as(key).isFalse();
            assertThat(n.has("relationships")).isTrue();       // 옛 행의 해금 판정 보조 경로가 읽는 값
            assertThat(n.has("npcs")).isTrue();
        }

        // 현재 상태(화면의 인물 도감, 기억 창)에는 누적 목록이 그대로 있다
        for (String key : List.of("fullNarrativeLog", "compressedMemories", "allEncounteredNPCs")) assertThat(view(u, id).get("status").has(key)).as("view " + key).isTrue();

        // 되감기 뒤에도 현재 상태에 누적 목록이 있다
        JsonNode rewound = body(as(u, post("/api/game/slots/-1/load")).andExpect(status().isOk()));
        for (String key : List.of("fullNarrativeLog", "compressedMemories", "allEncounteredNPCs")) assertThat(rewound.get("status").has(key)).as("rewound " + key).isTrue();

        // 슬롯 저장과 불러오기 뒤에도 마찬가지
        as(u, jsonBody(put("/api/game/slots/4"), Map.of("sessionId", id))).andExpect(status().isOk());
        JsonNode loaded = body(as(u, post("/api/game/slots/4/load")).andExpect(status().isOk()));
        for (String key : List.of("fullNarrativeLog", "compressedMemories", "allEncounteredNPCs")) assertThat(loaded.get("status").has(key)).as("loaded " + key).isTrue();
    }

    /** [11] 자동 저장으로 최신 게임을 한 턴 되감기 (상태, 메시지, 기억 함께 복원) 검증 */
    @Test
    void theAutosaveRewindsTheLatestGameByOneTurn() throws Exception {
        var u = newUser();
        String id = newGame(u);
        assertThat(slotPreview(u, -1)).as("no turn yet, nothing to rewind").isNull();

        playOk(u, id, "첫 입력", "첫 서사입니다.", statusJson(NO_NPCS));
        waitFor(() -> { try { return vectorCount(u, id) == 1; } catch (Exception e) { return false; } });
        playOk(u, id, "둘째 입력", "둘째 서사입니다.", statusJson(NO_NPCS, "rowan:200"));
        waitFor(() -> { try { return vectorCount(u, id) == 2; } catch (Exception e) { return false; } });
        assertThat(view(u, id).get("messages")).hasSize(5);

        JsonNode auto = slotPreview(u, -1);
        assertThat(auto.get("messages").get(0).get("content").stringValue()).startsWith("첫 서사입니다.");   // 직전 턴 데이터

        JsonNode rewound = body(as(u, post("/api/game/slots/-1/load")).andExpect(status().isOk()));
        assertThat(rewound.get("sessionId").stringValue()).isEqualTo(id);                          // 같은 게임, 한 턴 전 상태
        assertThat(rewound.get("turnNo").asInt()).isEqualTo(1);
        assertThat(rewound.get("messages")).hasSize(3);
        assertThat(vectorCount(u, id)).as("the undone turn is forgotten").isEqualTo(1);
        // 상태도 복원: 취소된 턴의 Rowan 호감도 제거
        JsonNode rowanRel = null;
        for (JsonNode r : rewound.get("status").get("relationships")) if ("rowan".equals(r.path("targetId").stringValue())) rowanRel = r;
        assertThat(rowanRel.get("affinity").asInt()).isNotEqualTo(200);

        // 이후 그 시점부터 게임 계속 진행
        playOk(u, id, "다른 입력", "다른 서사입니다.", statusJson(NO_NPCS));
        JsonNode after = view(u, id).get("messages");
        assertThat(after).hasSize(5);
        assertThat(after.get(4).get("content").stringValue()).startsWith("다른 서사입니다.");
        assertThat(after.toString()).doesNotContain("둘째 입력");                                // 취소된 턴은 완전히 삭제됨
    }

    /** [12] 현재 게임은 마지막 플레이 게임 하나만 유지, 새로 시작하면 이전 게임 삭제 검증 */
    @Test
    void theCurrentGameIsTheOneYouPlayedLastAndOnlyOneIsKept() throws Exception {
        var u = newUser();
        as(u, get("/api/game/current")).andExpect(status().isNotFound());
        String first = newGame(u);
        as(u, get("/api/game/current")).andExpect(status().isOk()).andExpect(jsonPath("$.sessionId").value(first));

        String second = newGame(u);                                                                // 새로 시작하면 저장하지 않은 게임 교체
        as(u, get("/api/game/current")).andExpect(jsonPath("$.sessionId").value(second));
        as(u, get("/api/game/sessions/" + first)).andExpect(status().isNotFound());

        as(u, delete("/api/game/sessions/" + second)).andExpect(status().isOk());
        as(u, get("/api/game/current")).andExpect(status().isNotFound());
        as(newUser(), delete("/api/game/sessions/" + second)).andExpect(status().isNotFound());
    }

    /** [13] 계정 진행도가 모든 게임의 Noa 최고 호감도와 저장 여부를 요약하는지 검증 */
    @Test
    void theAccountProgressSummarisesAllGames() throws Exception {
        var u = newUser();
        as(u, get("/api/game/progress")).andExpect(status().isOk()).andExpect(jsonPath("$.highestNoaAffinity").value(0))
                .andExpect(jsonPath("$.hasSavedGame").value(false)).andExpect(jsonPath("$.isEasterEggUnlocked").value(false));

        String id = newGame(u);
        playOk(u, id, "만난다", "서사", statusJson(NO_NPCS, "noa:140"));
        as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());
        String second = body(as(u, post("/api/game/slots/1/load"))).get("sessionId").stringValue();
        playOk(u, second, "더 만난다", "서사 2", statusJson(NO_NPCS, "noa:149"));

        as(u, get("/api/game/progress")).andExpect(jsonPath("$.highestNoaAffinity").value(149)).andExpect(jsonPath("$.hasSavedGame").value(true));
        as(newUser(), get("/api/game/progress")).andExpect(jsonPath("$.highestNoaAffinity").value(0));
        mvc.perform(get("/api/game/progress")).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ 인물 도구

    /** [14] 커스텀 인물 추가 시 관계 문구에서 추정한 시작 호감도로 합류 검증 */
    @Test
    void aCustomCharacterJoinsTheGameWithAStartingAffinityGuessedFromItsRelation() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.answer("{\"name\":\"렉스 (Rex)\",\"title\":\"정비공\",\"age\":\"30세\",\"gender\":\"남성\",\"tier\":\"12 (정비공)\",\"origin\":\"외곽\",\"job\":\"정비공\","
                + "\"relation\":\"Alex의 오랜 친구이자 은인\",\"appearance\":\"거친 손\",\"gear\":\"공구\",\"personality\":\"과묵함\",\"background\":\"과거\"}");

        JsonNode res = body(as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs"),
                Map.of("profile", Map.of("name", "렉스", "age", "30", "gender", "남성", "tier", "12", "cyberware", "", "background", "정비공")))).andExpect(status().isOk()));
        assertThat(res.get("appended").get(0).get("content").stringValue()).contains("NEW ENTITY REGISTERED");
        JsonNode rex = null;
        for (JsonNode r : res.get("status").get("relationships")) if ("렉스".equals(r.path("targetName").stringValue())) rex = r;
        assertThat(rex).isNotNull();
        assertThat(rex.get("affinity").asInt()).isEqualTo(500);                                   // 관계 문구의 "은인"
        boolean inScene = false;
        for (JsonNode n : res.get("status").get("npcs")) if ("렉스".equals(n.path("name").stringValue())) inScene = true;
        assertThat(inScene).isTrue();
        assertThat(res.get("coreData").toString()).contains("\"name\":\"렉스\"").doesNotContain("렉스 (Rex)").doesNotContain("12 (정비공)");   // 이름은 한글만, 티어는 숫자만
        JsonNode rexEntry = null;
        for (JsonNode c : res.get("coreData")) if ("렉스".equals(c.path("name").stringValue())) rexEntry = c;
        assertThat(rexEntry.path("englishName").stringValue()).isEqualTo("Rex");
        assertThat(rexEntry.path("tier").stringValue()).isEqualTo("12");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs"), Map.of("profile", Map.of("name", "")))).andExpect(status().isBadRequest());
    }

    /** [15] 조연 인물을 핵심 데이터베이스로 승격 검증 */
    @Test
    void aCharacterIsPromotedToTheCoreDatabase() throws Exception {
        var u = newUser();
        String id = newGame(u);
        // 스토리에 등장한 조연 인물
        playOk(u, id, "골목에 들어간다", "상인이 말을 건다.",
                statusJson("[{\"name\":\"상인 쿠로\",\"age\":\"40\",\"gender\":\"남성\",\"tier\":\"9\",\"specialty\":\"장물아비\",\"status\":\"정상\",\"action\":\"웃는다\"}]"));
        gemini.answer("{\"name\":\"쿠로 (Kuro)\",\"title\":\"장물아비\",\"age\":\"40세\",\"gender\":\"남성\",\"tier\":\"9 (장물아비)\",\"origin\":\"뒷골목\",\"job\":\"장물아비\","
                + "\"relation\":\"외부인\",\"appearance\":\"x\",\"gear\":\"y\",\"personality\":\"z\",\"background\":\"w\"}");

        JsonNode res = body(as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs/promote"), Map.of("npcName", "상인 쿠로"))).andExpect(status().isOk()));
        assertThat(res.get("appended").get(0).get("content").stringValue()).contains("ENTITY PROMOTED TO CORE DB");
        assertThat(res.get("coreData").toString()).contains("\"name\":\"쿠로\"").doesNotContain("쿠로 (Kuro)");   // 이름은 한글만, 괄호 영문은 보조 표기용 영문 이름으로 분리
        JsonNode kuro = null;
        for (JsonNode c : res.get("coreData")) if ("쿠로".equals(c.path("name").stringValue())) kuro = c;
        assertThat(kuro.path("englishName").stringValue()).isEqualTo("Kuro");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs/promote"), Map.of("npcName", " "))).andExpect(status().isBadRequest());
    }

    /** [16] 조연 인물만 삭제 가능 (플레이어와 핵심 인물은 409) 검증 */
    @Test
    void onlyMinorCharactersCanBeForgotten() throws Exception {
        var u = newUser();
        String id = newGame(u);
        playOk(u, id, "골목에 들어간다", "상인이 말을 건다.",
                statusJson("[{\"name\":\"상인 쿠로\",\"age\":\"40\",\"gender\":\"남성\",\"tier\":\"9\",\"specialty\":\"장물아비\",\"status\":\"정상\",\"action\":\"웃는다\"}]"));

        // 플레이어와 핵심 인물은 삭제 보호 대상
        as(u, delete("/api/game/sessions/" + id + "/npcs").param("name", "Alex")).andExpect(status().isConflict());
        as(u, delete("/api/game/sessions/" + id + "/npcs").param("name", "Rowan")).andExpect(status().isConflict());

        JsonNode res = body(as(u, delete("/api/game/sessions/" + id + "/npcs").param("name", "상인 쿠로")).andExpect(status().isOk()));
        for (JsonNode n : res.get("status").get("npcs")) assertThat(n.get("name").stringValue()).isNotEqualTo("상인 쿠로");
        assertThat(view(u, id).get("status").get("npcs").toString()).doesNotContain("상인 쿠로");
    }

    /** [17] 상태 단계가 열린 동안은 인물 도구 409, 타인 게임은 404 검증 */
    @Test
    void characterToolsAreRefusedWhileTheStatusIsOpenAndForOtherPlayersGames() throws Exception {
        var u = newUser();
        String id = newGame(u);
        gemini.answer("서사만");
        gemini.answer("not json");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "입력"))).andExpect(status().isOk());
        as(u, jsonBody(post("/api/game/sessions/" + id + "/npcs/promote"), Map.of("npcName", "누군가"))).andExpect(status().isConflict());
        as(u, delete("/api/game/sessions/" + id + "/npcs").param("name", "누군가")).andExpect(status().isConflict());

        as(newUser(), jsonBody(post("/api/game/sessions/" + id + "/npcs/promote"), Map.of("npcName", "누군가"))).andExpect(status().isNotFound());
        as(newUser(), delete("/api/game/sessions/" + id + "/npcs").param("name", "누군가")).andExpect(status().isNotFound());
    }

    /** [18] 응답 생성 중인 게임은 슬롯 불러오기, 되감기, 종료, 새 게임으로 지워지지 않음 (409), 끝나면 다시 허용 */
    @Test
    void aGameInTheMiddleOfAResponseCannotBeReplacedOrEnded() throws Exception {
        var u = newUser();
        String id = newGame(u);
        playOk(u, id, "입력", "서사입니다.", statusJson(NO_NPCS));
        as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());

        guard.runExclusive(List.of(id), () -> {
            try {
                String cp = uiTexts.publicBundle("ko").strings().get("system.busy_cp");
                as(u, post("/api/game/slots/1/load")).andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("SESSION_BUSY")).andExpect(jsonPath("$.error").value(cp));
                setMode(id, false, true);                                                      // NO.X. 활성: Noa 문구
                as(u, post("/api/game/slots/-1/load")).andExpect(status().isConflict())
                        .andExpect(jsonPath("$.error").value(uiTexts.gated("ko", "secret.noa.busy").get("secret.noa.busy")));
                setMode(id, true, true);                                                       // RW.X. 가 NO.X. 보다 우선: Rowan 문구
                as(u, delete("/api/game/sessions/" + id)).andExpect(status().isConflict())
                        .andExpect(jsonPath("$.error").value(uiTexts.gated("ko", "secret.rowan.busy").get("secret.rowan.busy")));
                setMode(id, false, false);
                as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isConflict());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return null;
        });

        as(u, get("/api/game/sessions/" + id)).andExpect(status().isOk());                      // 거절된 요청이 게임을 지우지 않음
        as(u, post("/api/game/slots/1/load")).andExpect(status().isOk());                       // 처리가 끝나면 허용
    }

    /** [19] 새 게임은 계정 언어로 언어가 고정되고(계정 언어가 없으면 기본 언어), 언어 값이 없는 이전 게임은 한국어로 읽힘 */
    @Test
    void aNewGameStoresTheAccountLanguageAndOldGamesDefaultToKorean() throws Exception {
        var u = newUser();
        String id = newGame(u);
        String firstJson = sessionRepo.findById(id).orElseThrow().getState();     // 다음 게임을 만들면 이 게임은 정리됨
        assertThat(GameState.parse(firstJson).language()).isEqualTo("ko");

        as(u, jsonBody(put("/api/auth/profile/language"), Map.of("language", "ko"))).andExpect(status().isOk());
        assertThat(GameState.parse(sessionRepo.findById(newGame(u)).orElseThrow().getState()).language()).isEqualTo("ko");

        String withoutLanguage = firstJson.replace("\"language\":\"ko\",", "").replace(",\"language\":\"ko\"", "");
        assertThat(withoutLanguage).doesNotContain("\"language\"");
        assertThat(GameState.parse(withoutLanguage).language()).isEqualTo("ko");
    }

    /** [18-2] 테스트용 Noa 호감도 직접 지정 (한 턴에 올릴 수 있는 폭에 제한이 있어 상태를 바로 고친다) */
    private void setNoaAffinity(String sessionId, double affinity) throws Exception {
        var session = sessionRepo.findById(sessionId).orElseThrow();
        var root = (tools.jackson.databind.node.ObjectNode) json.readTree(session.getState());
        var rels = (tools.jackson.databind.node.ArrayNode) root.path("status").path("relationships");
        boolean found = false;
        for (var r : rels) {
            if ("noa".equals(r.path("targetId").asString(""))) { ((tools.jackson.databind.node.ObjectNode) r).put("affinity", affinity); found = true; }
        }
        if (!found) rels.addObject().put("targetId", "noa").put("targetName", "Noa").put("affinity", affinity);
        session.update(root.toString(), session.getTurnNo());
        sessionRepo.save(session);
    }

    /** [18-1] 테스트용 세션 모드 지정 (RW.X., NO.X. 활성 플래그) */
    private void setMode(String sessionId, boolean rowan, boolean noa) {
        var session = sessionRepo.findById(sessionId).orElseThrow();
        GameState state = GameState.parse(session.getState());
        state.rowanEasterEggActive(rowan);
        state.easterEggActive(noa);
        session.update(state.toJson(), session.getTurnNo());
        sessionRepo.save(session);
    }
}
