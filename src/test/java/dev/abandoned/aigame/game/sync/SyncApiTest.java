package dev.abandoned.aigame.game.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.session.support.SessionGuard;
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
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** 이벤트 스트림(/api/game/events) 검증: 브라우저 탭 관점에서 같은 사용자의 다른 기기가 게임 변화와 초안에 대해 받는 알림. */
@Import(FakeGeminiConfig.class)
class SyncApiTest extends ApiTestBase {

    @Autowired FakeGeminiGateway gemini;
    @Autowired SessionGuard guard;
    @Autowired SessionEvents events;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);
    private static final String STATUS = "{\"thinking\":\"x\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
            + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[],\"npcMemory\":[]}";

    /** [1] 각 테스트 전에 가짜 Gemini 큐와 기록 초기화 */
    @BeforeEach
    void reset() { gemini.reset(); }

    /** 열린 스트림: 지금까지 기록된 이벤트를 파싱해 제공. */
    private record Stream(MvcResult result) {
        /**
         * [1] 응답 본문에서 완결된 이벤트(빈 줄로 끝남)만 {이름, 데이터} 로 파싱
         *
         * 서버 송신 스레드가 쓰는 중에 읽으면 복사가 실패할 수 있어 최대 50회 재시도.
         */
        List<String[]> events() throws Exception {
            String text;
            for (int attempt = 0; ; attempt++) {
                try {
                    text = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);   // EventSource 는 항상 UTF-8 로 읽음
                    break;
                } catch (java.util.ConcurrentModificationException | IndexOutOfBoundsException e) {
                    if (attempt >= 50) throw e;
                    Thread.sleep(5);
                }
            }
            List<String[]> list = new ArrayList<>();
            String[] blocks = text.split("\n\n", -1);                    // 마지막 조각은 비었거나 쓰는 중인 이벤트
            for (int b = 0; b < blocks.length - 1; b++) {
                String block = blocks[b];
                if (block.isBlank() || block.startsWith(":")) continue;
                String name = null, data = null;
                for (String line : block.split("\n")) {
                    if (line.startsWith("event:")) name = line.substring(6).strip();
                    if (line.startsWith("data:")) data = line.substring(5).strip();
                }
                list.add(new String[]{name, data});
            }
            return list;
        }
    }

    /** [2] 이벤트 스트림을 열고 hello 수신까지 대기 */
    private Stream open(Session s) throws Exception {
        MvcResult res = as(s, get("/api/game/events")).andExpect(request().asyncStarted()).andReturn();
        Stream stream = new Stream(res);
        waitFor(() -> !stream.events().isEmpty());
        return stream;
    }

    /** 대기 조건. */
    private interface Check { boolean ok() throws Exception; }

    /**
     * [3] 조건이 참이 될 때까지 20ms 간격으로 대기
     *
     * @throws AssertionError 5초 안에 충족되지 않을 때 발생
     */
    private static void waitFor(Check condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.ok()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out waiting for an event");
            Thread.sleep(20);
        }
    }

    /** [4] 지금까지 발행된 이벤트가 모두 기록될 때까지 대기 (인자는 사용하지 않음) */
    private void settle(Stream... streams) throws Exception {
        events.drain();
    }

    /** [5] 이벤트의 데이터 부분을 JSON 으로 파싱 */
    private JsonNode data(String[] event) throws Exception { return json.readTree(event[1]); }

    /**
     * [6] 게임 세션 생성 (201 확인)
     *
     * @param clientId X-Client-Id 헤더 값, null 이면 헤더 생략
     * @return 생성된 sessionId
     */
    private String create(Session s, String clientId) throws Exception {
        var req = jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX));
        if (clientId != null) req.header("X-Client-Id", clientId);
        var res = as(s, req).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    /**
     * [7] 가짜 모델 응답(서사, 상태)을 큐에 넣고 턴 요청 (200 확인)
     *
     * @param stage 단계 지정(null 이면 생략)
     */
    private void turn(Session s, String id, String clientId, String stage) throws Exception {
        gemini.answer("서사 한 줄");
        gemini.answer(STATUS);
        var req = jsonBody(post("/api/game/sessions/" + id + "/turn"), stage == null ? Map.of("message", "간다") : Map.of("message", "간다", "stage", stage));
        if (clientId != null) req.header("X-Client-Id", clientId);
        as(s, req).andExpect(status().isOk());
    }

    /** [8] 로그인 없이 스트림 접속 시 401 */
    @Test
    void theStreamNeedsLogin() throws Exception {
        mvc.perform(get("/api/game/events")).andExpect(status().isUnauthorized());
    }

    /** [9] 스트림 응답은 text/event-stream 이며 캐시와 프록시 버퍼링 금지 헤더 포함 */
    @Test
    void theStreamIsAnEventStreamThatNothingMayBuffer() throws Exception {
        var u = newUser();
        MvcResult res = as(u, get("/api/game/events")).andExpect(request().asyncStarted()).andReturn();
        waitFor(() -> res.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("event:hello"));
        assertThat(res.getResponse().getContentType()).startsWith("text/event-stream");
        assertThat(res.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(res.getResponse().getHeader("X-Accel-Buffering")).isEqualTo("no");
    }

    /** [10] 탭은 hello 후 다른 기기의 생성, 턴(busy, changed), 종료를 순서대로 수신하고 늦게 접속한 탭은 현재 상태를 hello 로 받음 */
    @Test
    void aTabHearsHelloThenWhatTheOtherDeviceDoes() throws Exception {
        var u = newUser();
        Stream tab = open(u);
        var events = tab.events();
        assertThat(events.get(0)[0]).isEqualTo("hello");
        assertThat(data(events.get(0)).get("sessionId").isNull()).isTrue();
        assertThat(data(events.get(0)).get("turnNo").asInt()).isZero();

        String id = create(u, "phone-1");
        turn(u, id, "phone-1", null);
        settle();
        events = tab.events();
        assertThat(events.stream().map(e -> e[0]).toList()).containsExactly("hello", "changed", "busy", "changed");
        JsonNode created = data(events.get(1));
        assertThat(created.get("sessionId").stringValue()).isEqualTo(id);
        assertThat(created.get("turnNo").asInt()).isZero();
        assertThat(created.get("origin").stringValue()).isEqualTo("phone-1");
        JsonNode busy = data(events.get(2));
        assertThat(busy.get("sessionId").stringValue()).isEqualTo(id);
        assertThat(busy.get("origin").stringValue()).isEqualTo("phone-1");
        assertThat(busy.size()).isEqualTo(2);
        JsonNode changed = data(events.get(3));
        assertThat(changed.get("sessionId").stringValue()).isEqualTo(id);
        assertThat(changed.get("turnNo").asInt()).isEqualTo(1);
        assertThat(changed.get("origin").stringValue()).isEqualTo("phone-1");

        // 지금 접속한 탭은 hello 로 현재 게임 상태를 받음
        Stream late = open(u);
        JsonNode hello = data(late.events().get(0));
        assertThat(hello.get("sessionId").stringValue()).isEqualTo(id);
        assertThat(hello.get("turnNo").asInt()).isEqualTo(1);

        // 게임 종료: 진행 중인 게임 없음
        as(u, delete("/api/game/sessions/" + id).header("X-Client-Id", "phone-1")).andExpect(status().isOk());
        settle();
        var last = tab.events().get(tab.events().size() - 1);
        assertThat(last[0]).isEqualTo("changed");
        assertThat(data(last).get("sessionId").isNull()).isTrue();
        assertThat(data(last).get("turnNo").asInt()).isZero();
    }

    /** [11] 2단계 턴(서사, 상태)은 단계마다 busy, changed 를 알리고 슬롯 변경도 changed 로 알림 */
    @Test
    void theTwoStepTurnAnnouncesEachStepAndASlotChangeIsAChange() throws Exception {
        var u = newUser();
        String id = create(u, null);
        Stream tab = open(u);
        gemini.answer("서사 한 줄");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "간다", "stage", "narrative"))).andExpect(status().isOk());
        gemini.answer(STATUS);
        as(u, post("/api/game/sessions/" + id + "/status")).andExpect(status().isOk());
        as(u, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());
        settle();
        List<String> names = tab.events().stream().map(e -> e[0]).toList();
        assertThat(names).containsExactly("hello", "busy", "changed", "busy", "changed", "changed");
        assertThat(data(tab.events().get(1)).get("origin").isNull()).isTrue();             // client id 를 보내지 않음
    }

    /** [12] 다른 사용자의 스트림은 hello 외에 아무 이벤트도 받지 않음 */
    @Test
    void aSecondUserNeverHearsAnything() throws Exception {
        var a = newUser();
        var b = newUser();
        Stream others = open(b);
        Stream mine = open(a);
        String id = create(a, "x");
        turn(a, id, "x", null);
        settle();
        assertThat(mine.events().size()).isEqualTo(4);
        assertThat(others.events().stream().map(e -> e[0]).toList()).containsExactly("hello");
        assertThat(data(others.events().get(0)).get("sessionId").isNull()).isTrue();
    }

    /** [13] SessionGuard 가 거절한 요청은 어떤 이벤트도 발행하지 않음 */
    @Test
    void aRequestTheGuardRefusedSaysNothingAtAll() throws Exception {
        var u = newUser();
        String id = create(u, null);
        Stream tab = open(u);
        // 다른 요청이 게임을 점유 중: 이 요청은 가드의 409 를 받음
        guard.run(id, () -> {
            try {
                as(u, jsonBody(post("/api/game/sessions/" + id + "/turn").header("X-Client-Id", "tab-b"), Map.of("message", "동시에")))
                        .andExpect(status().isConflict());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            return null;
        });
        settle();
        assertThat(tab.events().stream().map(e -> e[0]).toList()).containsExactly("hello");
    }

    /** [14] 변화 없이 끝난 요청은 busy 후 idle 로 알림 (가드 안에서 거절된 409, 가드 전에 거절된 400 구분) */
    @Test
    void aTurnThatEndsWithoutChangingAnythingIsIdle() throws Exception {
        var u = newUser();
        String id = create(u, null);
        gemini.answer("서사 한 줄");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "간다", "stage", "narrative"))).andExpect(status().isOk());
        Stream tab = open(u);
        // 서사가 상태 단계를 기다리는 중: 새 턴은 가드 안에서 거절 (409, 가드 자체의 거절은 아님)
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn").header("X-Client-Id", "tab-b"), Map.of("message", "또"))).andExpect(status().isConflict());
        // 대기 중이 아닌 상태 요청도 거절하고, 빈 메시지는 가드에 도달하지 않음
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", " "))).andExpect(status().isBadRequest());
        settle();
        var events = tab.events();
        assertThat(events.stream().map(e -> e[0]).toList()).containsExactly("hello", "busy", "idle");
        assertThat(data(events.get(2)).get("sessionId").stringValue()).isEqualTo(id);
        assertThat(data(events.get(2)).get("origin").stringValue()).isEqualTo("tab-b");
    }

    /** [15] 없는 게임이나 남의 게임 요청은 busy, idle 만 남기고 changed 는 발행하지 않음 */
    @Test
    void aNotFoundGameAndAForeignGameSayNothing() throws Exception {
        var u = newUser();
        Stream tab = open(u);
        as(u, jsonBody(post("/api/game/sessions/00000000-0000-0000-0000-000000000000/turn"), Map.of("message", "x"))).andExpect(status().isNotFound());
        as(u, delete("/api/game/sessions/00000000-0000-0000-0000-000000000000")).andExpect(status().isNotFound());
        settle();
        // 없는 게임은 가드를 잠시 점유해 busy 후 idle, 삭제 요청은 가드를 잡지 않음
        assertThat(tab.events().stream().map(e -> e[0]).toList()).containsExactly("hello", "busy", "idle");
    }

    /** [16] X-Client-Id 는 허용 형식(길이 64 이하, 영숫자, _, -)만 origin 으로 사용, 나머지는 null */
    @Test
    void theClientIdIsOnlyAcceptedInItsAllowedForm() throws Exception {
        var u = newUser();
        Stream tab = open(u);
        create(u, "bad id!");
        create(u, "x".repeat(65));
        create(u, "ok_ID-1");
        settle();
        var events = tab.events();
        assertThat(data(events.get(1)).get("origin").isNull()).isTrue();
        assertThat(data(events.get(2)).get("origin").isNull()).isTrue();
        assertThat(data(events.get(3)).get("origin").stringValue()).isEqualTo("ok_ID-1");
    }

    /**
     * [17] 초안 저장 (204 확인) 후 200ms 대기
     *
     * 150ms 미만 간격의 갱신은 설계상 버려지므로 대기 필수.
     *
     * @param clientId X-Client-Id 헤더 값, null 이면 생략
     */
    private void putDraft(Session s, String id, String text, String clientId) throws Exception {
        var req = jsonBody(put("/api/game/sessions/" + id + "/draft"), Map.of("text", text));
        if (clientId != null) req.header("X-Client-Id", clientId);
        as(s, req).andExpect(status().isNoContent());
        Thread.sleep(200);
    }

    /** [18] 초안은 origin 과 함께 다른 탭에 전달되며 busy, changed 는 발행하지 않음 */
    @Test
    void aDraftReachesTheOtherTabsWithItsOriginAndIsNeitherBusyNorChanged() throws Exception {
        var u = newUser();
        String id = create(u, null);
        Stream pc = open(u);
        putDraft(u, id, "여기까지 쓴 글", "phone-1");
        putDraft(u, id, "여기까지 쓴 글 계속", "phone-1");
        settle();
        var events = pc.events();
        assertThat(events.stream().map(e -> e[0]).toList()).containsExactly("hello", "draft", "draft");
        JsonNode d = data(events.get(2));
        assertThat(d.get("sessionId").stringValue()).isEqualTo(id);
        assertThat(d.get("text").stringValue()).isEqualTo("여기까지 쓴 글 계속");
        assertThat(d.get("origin").stringValue()).isEqualTo("phone-1");
        assertThat(d.size()).isEqualTo(3);
        assertThat(data(events.get(0)).get("draft").isNull()).isTrue();
    }

    /** [19] 초안은 소유자만 저장 가능(남의 게임 404, 없는 게임 404, 미인증 401)하고 다른 사용자에게 전달되지 않음 */
    @Test
    void aDraftIsOnlyForTheOwnerAndNeverReachesAnotherUser() throws Exception {
        var a = newUser();
        var b = newUser();
        String id = create(a, null);
        Stream others = open(b);
        as(b, jsonBody(put("/api/game/sessions/" + id + "/draft"), Map.of("text", "남의 게임"))).andExpect(status().isNotFound());
        as(a, jsonBody(put("/api/game/sessions/00000000-0000-0000-0000-000000000000/draft"), Map.of("text", "x"))).andExpect(status().isNotFound());
        mvc.perform(jsonBody(put("/api/game/sessions/" + id + "/draft"), Map.of("text", "x"))).andExpect(status().isUnauthorized());
        putDraft(a, id, "내 글", null);
        settle();
        assertThat(others.events().stream().map(e -> e[0]).toList()).containsExactly("hello");
        assertThat(data(open(b).events().get(0)).get("draft").isNull()).isTrue();
        // 세이브 슬롯은 입력 대상 게임이 아님
        as(a, jsonBody(put("/api/game/slots/1"), Map.of("sessionId", id))).andExpect(status().isOk());
    }

    /** [20] 초안은 4000자 한도(초과 400, text 누락 400), 빈 텍스트는 삭제로 처리하며 너무 이름 판정에서 제외 */
    @Test
    void aDraftHasALimitAndAnEmptyOneClears() throws Exception {
        var u = newUser();
        String id = create(u, null);
        String path = "/api/game/sessions/" + id + "/draft";
        as(u, jsonBody(put(path), Map.of("text", "가".repeat(4001)))).andExpect(status().isBadRequest());
        as(u, jsonBody(put(path), "{}")).andExpect(status().isBadRequest());
        as(u, jsonBody(put(path), Map.of("text", "가".repeat(4000)))).andExpect(status().isNoContent());
        Thread.sleep(200);
        Stream tab = open(u);
        assertThat(data(tab.events().get(0)).get("draft").stringValue()).hasSize(4000);

        as(u, jsonBody(put(path), Map.of("text", ""))).andExpect(status().isNoContent());
        settle();
        var last = tab.events().get(tab.events().size() - 1);
        assertThat(last[0]).isEqualTo("draft");
        assertThat(data(last).get("text").stringValue()).isEmpty();
        assertThat(data(open(u).events().get(0)).get("draft").isNull()).isTrue();
    }

    /** [21] 나중에 접속한 탭은 hello 에서 최신 초안 수신 */
    @Test
    void aTabThatConnectsLaterGetsTheLatestDraftInItsHello() throws Exception {
        var u = newUser();
        String id = create(u, null);
        putDraft(u, id, "먼저 쓴 글", null);
        putDraft(u, id, "나중에 쓴 글", null);
        assertThat(data(open(u).events().get(0)).get("draft").stringValue()).isEqualTo("나중에 쓴 글");
    }

    /** [22] 턴을 보내면 초안 삭제, 추가 이벤트 발행 없음 */
    @Test
    void sendingTheTurnDropsTheDraftAndNothingExtraIsPublished() throws Exception {
        var u = newUser();
        String id = create(u, null);
        Stream tab = open(u);
        putDraft(u, id, "보낼 글", "pc");
        turn(u, id, "pc", null);
        settle();
        assertThat(tab.events().stream().map(e -> e[0]).toList()).containsExactly("hello", "draft", "busy", "changed");
        assertThat(data(open(u).events().get(0)).get("draft").isNull()).isTrue();
    }

    /** [23] 초안 본문은 어떤 로그에도 남지 않음 (루트 로거 전체 레벨로 수집해 확인) */
    @Test
    void theDraftTextIsNeverLogged() throws Exception {
        var u = newUser();
        String id = create(u, null);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var root = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var previous = root.getLevel();
        root.setLevel(ch.qos.logback.classic.Level.ALL);
        root.addAppender(appender);
        try {
            putDraft(u, id, "비밀스러운 한 줄 초안", null);
            as(u, jsonBody(put("/api/game/sessions/" + id + "/draft"), Map.of("text", "가".repeat(5000)))).andExpect(status().isBadRequest());
            settle();
        } finally {
            root.detachAppender(appender);
            root.setLevel(previous);
        }
        assertThat(appender.list).isNotEmpty();
        assertThat(appender.list).noneMatch(e -> e.getFormattedMessage().contains("비밀스러운") || e.getFormattedMessage().contains("가가가가"));
    }

    /** [24] 어떤 이벤트에도 스토리 본문이나 캐릭터 이름이 없고, 필드는 sessionId, turnNo, origin, draft 의 문자열, 숫자, null 만 허용 */
    @Test
    void noEventEverCarriesStoryText() throws Exception {
        var u = newUser();
        Stream tab = open(u);
        String id = create(u, "p");
        turn(u, id, "p", null);
        as(u, jsonBody(put("/api/game/slots/2"), Map.of("sessionId", id))).andExpect(status().isOk());
        as(u, delete("/api/game/sessions/" + id)).andExpect(status().isOk());
        settle();
        String all = tab.result().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var data = new ClasspathGameData();
        assertThat(all).doesNotContain("서사 한 줄").doesNotContain("Alex").doesNotContain("Noa").doesNotContain("Rowan").doesNotContain("N0-A").doesNotContain("Echo");
        for (String[] e : tab.events()) {
            JsonNode d = data(e);
            assertThat(e[0]).isIn("hello", "busy", "idle", "changed");
            d.propertyNames().forEach(k -> assertThat(k).isIn("sessionId", "turnNo", "origin", "draft"));
            d.properties().forEach(f -> assertThat(f.getValue().isString() || f.getValue().isNumber() || f.getValue().isNull()).isTrue());
        }
        assertThat(data.coreLoreData()).isNotEmpty();
    }
}
