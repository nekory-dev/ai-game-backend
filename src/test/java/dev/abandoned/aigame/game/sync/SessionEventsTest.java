package dev.abandoned.aigame.game.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** SessionEvents 검증: 사용자별 SSE 이벤트 전달 순서, 연결 수 제한, 끊긴 연결 정리, heartbeat, 종료 처리. */
class SessionEventsTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private SessionEvents events;

    /** [1] 테스트마다 새 SessionEvents 생성 */
    @BeforeEach
    void create() { events = new SessionEvents(new DraftStore()); }

    /** [2] 테스트 후 SessionEvents 종료 */
    @AfterEach
    void close() { events.shutdown(); }

    /** 전송받은 내용을 기록하는 가짜 연결. {@code dead} 를 켜면 닫힌 브라우저 탭처럼 모든 쓰기가 실패. */
    private static class FakeSink implements SessionEvents.Sink {
        final List<String> received = Collections.synchronizedList(new ArrayList<>());
        volatile boolean dead;
        volatile boolean completed;

        /** [1] dead 면 IOException, 아니면 "이벤트 데이터" 형태로 기록 */
        @Override public void send(String event, String data) throws IOException {
            if (dead) throw new IOException("broken pipe");
            received.add(event + " " + data);
        }
        /** [2] dead 면 IOException, 아니면 ":주석" 형태로 기록 */
        @Override public void comment(String text) throws IOException {
            if (dead) throw new IOException("broken pipe");
            received.add(":" + text);
        }
        @Override public void complete() { completed = true; }
    }

    /** [3] 기대 수신 문자열 생성: 이벤트 이름과 sessionId JSON */
    private static String ev(String event, String sessionId) {
        return event + " {\"sessionId\":\"" + sessionId + "\"}";
    }

    /** [4] 키 하나짜리 JSON 객체 생성 */
    private static ObjectNode data(String key, String value) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put(key, value);
        return n;
    }

    /** [5] 사용자 연결을 붙이고 hello 전송(sessionId=s-{user})까지 처리한 가짜 연결 반환 */
    private FakeSink connect(long user) {
        FakeSink sink = new FakeSink();
        events.attach(user, sink, data("sessionId", "s-" + user));
        events.drain();
        return sink;
    }

    /** [6] hello 가 먼저 가고, 이후 이벤트는 발행 순서대로 같은 사용자의 모든 연결에만 전달 */
    @Test
    void helloComesFirstThenEventsInOrderToTheSameUserOnly() {
        FakeSink mine = connect(1);
        FakeSink myOtherTab = connect(1);
        FakeSink someoneElse = connect(2);

        events.publish(1, "busy", data("sessionId", "g1"));
        events.publish(1, "changed", data("sessionId", "g1"));
        events.drain();

        assertThat(mine.received).containsExactly(ev("hello", "s-1"), ev("busy", "g1"),
                ev("changed", "g1"));
        assertThat(myOtherTab.received).hasSize(3);
        assertThat(someoneElse.received).containsExactly(ev("hello", "s-2"));
    }

    /** [7] 연결 전에 발행된 이벤트는 hello 보다 먼저 도달하지 않음 */
    @Test
    void anEventPublishedBeforeTheStreamJoinedNeverReachesItBeforeItsHello() {
        events.publish(1, "changed", data("sessionId", "early"));
        FakeSink late = connect(1);
        events.publish(1, "changed", data("sessionId", "later"));
        events.drain();
        assertThat(late.received).hasSize(2);
        assertThat(late.received.get(0)).startsWith("hello");
        assertThat(late.received.get(1)).contains("later");
    }

    /** [8] 사용자당 최대 8개 연결, 초과 시 가장 오래된 연결 종료 (다른 사용자는 별도 한도) */
    @Test
    void atMostEightStreamsPerUserTheOldestIsClosed() {
        List<FakeSink> sinks = new ArrayList<>();
        for (int i = 0; i < 9; i++) sinks.add(connect(1));
        assertThat(sinks.get(0).completed).isTrue();
        for (int i = 1; i < 9; i++) assertThat(sinks.get(i).completed).isFalse();
        assertThat(events.streamCount(1)).isEqualTo(8);

        events.publish(1, "changed", data("sessionId", "g"));
        events.drain();
        assertThat(sinks.get(0).received).hasSize(1);              // hello 만 받음, 이후 수신 없음
        assertThat(sinks.get(8).received).hasSize(2);
        assertThat(connect(2).completed).isFalse();               // 다른 사용자는 별도로 8개 허용
    }

    /** [9] 쓰기에 실패한 연결은 제거하고 다른 연결에는 영향 없음 */
    @Test
    void aDeadStreamIsDroppedWithoutDisturbingTheOthers() {
        FakeSink dead = connect(1);
        FakeSink alive = connect(1);
        dead.dead = true;

        events.publish(1, "changed", data("sessionId", "g"));
        events.drain();

        assertThat(dead.completed).isTrue();
        assertThat(events.streamCount(1)).isEqualTo(1);
        assertThat(alive.received).hasSize(2);
        events.publish(1, "changed", data("sessionId", "g2"));
        events.drain();
        assertThat(alive.received).hasSize(3);
        assertThat(dead.received).hasSize(1);
    }

    /** [10] heartbeat 는 ":ping" 주석으로 전송하며 끊긴 연결을 찾아 정리 */
    @Test
    void theHeartbeatIsACommentAndFindsDeadStreams() {
        FakeSink alive = connect(1);
        FakeSink dead = connect(1);
        dead.dead = true;

        events.heartbeat();
        events.drain();

        assertThat(alive.received).containsExactly(ev("hello", "s-1"), ":ping");
        assertThat(dead.completed).isTrue();
        assertThat(events.streamCount(1)).isEqualTo(1);
    }

    /** [11] shutdown 이 모든 연결을 닫아 graceful 종료를 지연시키지 않음 */
    @Test
    void shutdownClosesEveryStreamSoTheGracefulStopIsNotHeldUp() {
        FakeSink a = connect(1);
        FakeSink b = connect(2);
        events.shutdown();
        assertThat(a.completed).isTrue();
        assertThat(b.completed).isTrue();
        assertThat(events.streamCount(1)).isZero();
        events.publish(1, "changed", data("sessionId", "g"));            // 종료 후 발행해도 오류 없음
    }

    /** [12] 전송 중 예외가 나도 발행 호출자에게 전파하지 않고 해당 연결만 종료 */
    @Test
    void aFailingPublishNeverReachesTheCaller() {
        FakeSink sink = new FakeSink() {
            @Override public void send(String event, String data) throws IOException { throw new IllegalStateException("boom"); }
        };
        events.attach(1, sink, data("sessionId", "x"));
        events.drain();
        events.publish(1, "changed", data("sessionId", "g"));
        events.drain();
        assertThat(sink.completed).isTrue();
    }
}
