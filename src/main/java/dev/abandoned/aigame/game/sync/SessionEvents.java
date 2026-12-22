package dev.abandoned.aigame.game.sync;

import dev.abandoned.aigame.security.AuthUser;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 사용자의 열린 탭 전체에 게임 변경을 알리는 SSE(Server-Sent Events) 발행기. 두 번째 기기가 변경을 따라가도록 한다.
 * <p>
 * 스트림은 메모리에 보관 (단일 JVM). 백엔드 인스턴스를 늘리려면 {@link #publish} 앞에 공유 채널(Redis, DB)이 필요하며 나머지 코드는 그대로 둔다.
 * <p>
 * 이벤트에는 id, 숫자, 발신 클라이언트 id 만 싣고 스토리 본문은 절대 싣지 않는다. 전송은 백그라운드 스레드 하나에서 순서대로 처리하므로
 * 느리거나 끊긴 연결이 이벤트를 일으킨 요청을 지연시키거나 깨뜨리지 않는다.
 */
@Component
public class SessionEvents {
    private static final Logger log = LoggerFactory.getLogger(SessionEvents.class);
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 스트림 종료 시 브라우저가 자동 재접속하므로 주기적으로 스트림을 교체해도 안전하다. */
    static final long TIMEOUT_MS = 55 * 60 * 1000L;
    static final int MAX_PER_USER = 8;

    /** 게임을 일정 시간 busy 로 만드는 요청: POST /api/game/sessions/{id}/(turn|status|retry-status|skip-status). */
    private static final Pattern TURN_LIKE = Pattern.compile("^/api/game/sessions/[^/]+/(turn|status|retry-status|skip-status)$");
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    static final String BUSY_ATTR = "cp.sync.busySession";

    /** 이벤트 전송 대상. 운영에서는 브라우저 연결, 테스트에서는 기록용 가짜 구현. */
    interface Sink {
        /**
         * [1] 이벤트 전송
         */
        void send(String event, String data) throws IOException;

        /**
         * [2] 주석 줄 전송 (연결 유지용)
         */
        void comment(String text) throws IOException;

        /**
         * [3] 스트림 종료
         */
        void complete();
    }

    private final DraftStore drafts;
    private final Map<Long, List<Sink>> sinks = new ConcurrentHashMap<>();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sse-events");
        t.setDaemon(true);
        return t;
    });

    public SessionEvents(DraftStore drafts) {
        this.drafts = drafts;
    }

    // ------------------------------------------------------------------ 스트림

    /**
     * [1] 사용자 SSE 스트림 개설
     *
     * <p>hello 는 클라이언트가 가장 먼저 읽는 이벤트. 종료, 타임아웃, 오류 시 등록에서 제거한다.
     * emitter 단위 동기화로 동시 전송을 막는다.
     */
    public SseEmitter open(long userId, ObjectNode hello) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        Sink sink = new Sink() {
            @Override public void send(String event, String data) throws IOException {
                synchronized (emitter) { emitter.send(SseEmitter.event().name(event).data(data)); }
            }
            @Override public void comment(String text) throws IOException {
                synchronized (emitter) { emitter.send(SseEmitter.event().comment(text)); }
            }
            @Override public void complete() {
                try { synchronized (emitter) { emitter.complete(); } } catch (RuntimeException ignored) { /* already closed */ }
            }
        };
        emitter.onCompletion(() -> remove(userId, sink));
        emitter.onTimeout(() -> { remove(userId, sink); sink.complete(); });
        emitter.onError(e -> remove(userId, sink));
        attach(userId, sink, hello);
        return emitter;
    }

    /**
     * [2] hello 전송 후 스트림 등록
     *
     * <p>hello 전송 이후에 등록하므로 그 사이 발행된 이벤트가 hello 보다 먼저 도착하지 않는다.
     * 사용자당 최대 8개 탭 유지, 초과 시 가장 오래된 스트림 종료.
     */
    void attach(long userId, Sink sink, ObjectNode hello) {
        sender.execute(() -> {
            try {
                sink.send("hello", hello.toString());
            } catch (IOException | RuntimeException e) {
                sink.complete();
                return;
            }
            List<Sink> mine = sinks.computeIfAbsent(userId, k -> new ArrayList<>());
            Sink oldest = null;
            synchronized (mine) {
                mine.add(sink);
                if (mine.size() > MAX_PER_USER) oldest = mine.remove(0);   // 사용자당 최대 8탭, 초과분은 가장 오래된 것부터 종료
            }
            if (oldest != null) oldest.complete();
        });
    }

    /**
     * [3] 스트림 등록 해제
     */
    private void remove(long userId, Sink sink) {
        List<Sink> mine = sinks.get(userId);
        if (mine == null) return;
        synchronized (mine) { mine.remove(sink); }
    }

    /**
     * [4] 사용자의 열린 스트림 수 조회 (테스트용)
     */
    int streamCount(long userId) {
        List<Sink> mine = sinks.get(userId);
        if (mine == null) return 0;
        synchronized (mine) { return mine.size(); }
    }

    // ------------------------------------------------------------------ 발행

    /**
     * [5] 사용자의 열린 스트림 전체에 이벤트 발행
     *
     * <p>전송 큐에 넣고 즉시 반환. 전송 실패는 버린다.
     */
    public void publish(long userId, String event, ObjectNode data) {
        String json = data.toString();
        try {
            sender.execute(() -> deliver(userId, event, json));
        } catch (RuntimeException e) {
            log.debug("Event dropped: {}", e.toString());          // 종료 중
        }
    }

    /**
     * [6] 스트림별 이벤트 전송
     *
     * <p>전송 실패한 스트림은 등록 해제 후 종료.
     */
    private void deliver(long userId, String event, String json) {
        for (Sink sink : snapshot(userId)) {
            try {
                sink.send(event, json);
            } catch (IOException | RuntimeException e) {
                remove(userId, sink);
                sink.complete();
            }
        }
    }

    /**
     * [7] 사용자 스트림 목록 복사본 조회
     */
    private List<Sink> snapshot(long userId) {
        List<Sink> mine = sinks.get(userId);
        if (mine == null) return List.of();
        synchronized (mine) { return List.copyOf(mine); }
    }

    /**
     * [8] 전체 스트림에 ping 주석 전송 (20초 주기)
     *
     * <p>유휴 스트림을 프록시가 닫지 않게 하고, 쓰기 실패로 끊어진 연결을 찾아 정리한다. 빈 사용자 항목도 제거.
     */
    @Scheduled(fixedDelay = 20_000, initialDelay = 20_000)
    public void heartbeat() {
        try {
            sender.execute(() -> {
                for (Map.Entry<Long, List<Sink>> e : sinks.entrySet()) {
                    for (Sink sink : snapshot(e.getKey())) {
                        try {
                            sink.comment("ping");
                        } catch (IOException | RuntimeException ex) {
                            remove(e.getKey(), sink);
                            sink.complete();
                        }
                    }
                }
                sinks.values().removeIf(List::isEmpty);
            });
        } catch (RuntimeException e) {
            log.debug("Heartbeat skipped: {}", e.toString());
        }
    }

    /**
     * [9] 큐에 쌓인 전송 완료 대기 (테스트용)
     *
     * @throws IllegalStateException 10초 내 완료되지 않거나 대기 중 오류 시 발생
     */
    void drain() {
        try {
            sender.submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * [10] 종료 시 전체 스트림 종료 및 전송 스레드 중지
     *
     * <p>server.shutdown=graceful 이 열린 요청을 기다리므로 스트림이 남아 있으면 종료가 지연된다.
     */
    @PreDestroy
    public void shutdown() {
        try {
            sender.submit(() -> {
                for (List<Sink> mine : sinks.values()) for (Sink sink : snapshot(mine)) sink.complete();
                sinks.clear();
            }).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.debug("Streams were not closed in time: {}", e.toString());
        }
        sender.shutdownNow();
    }

    /**
     * [11] 스트림 목록 복사본 조회 (목록 단위 동기화)
     */
    private static List<Sink> snapshot(List<Sink> mine) {
        synchronized (mine) { return List.copyOf(mine); }
    }

    // ------------------------------------------------------------------ 게임 API 이벤트

    /**
     * [12] busy 이벤트 발행
     *
     * <p>가드가 턴성 요청에 게임 소유를 부여한 뒤에 호출하므로 가드가 거절한 요청은 여기까지 오지 않는다.
     * POST 이고 TURN_LIKE 경로이며 로그인 사용자일 때만 발행. 요청 처리에 영향을 주지 않도록 예외는 삼킨다.
     *
     * @param sessionId busy 상태가 된 세션 id
     */
    public void busy(String sessionId) {
        try {
            HttpServletRequest request = currentRequest();
            if (request == null || !"POST".equals(request.getMethod()) || !TURN_LIKE.matcher(request.getRequestURI()).matches()) return;
            Long userId = currentUser();
            if (userId == null) return;
            request.setAttribute(BUSY_ATTR, sessionId);
            publish(userId, "busy", sessionOf(sessionId, originOf(request)));
        } catch (RuntimeException e) {
            log.debug("No busy event: {}", e.toString());          // 요청 자체에 영향 금지
        }
    }

    /**
     * [13] 처리 완료 요청 결과를 다른 탭용 이벤트로 발행
     *
     * <p>응답 확정 후 호출. 2xx 성공이면 초안을 비우고 changed 발행, 실패했고 busy 였던 요청이면 idle 발행.
     *
     * @param failed 요청 중 예외 발생 여부
     * @param workingSessionId 진행 중 게임 세션 id (없으면 null)
     */
    public void finished(HttpServletRequest request, int status, boolean failed, long userId, String workingSessionId, int turnNo) {
        String origin = originOf(request);
        if (!failed && status >= 200 && status < 300) {
            drafts.clearUser(userId);                                      // 입력한 글이 전송됐거나 게임이 사라짐
            ObjectNode changed = MAPPER.createObjectNode();
            if (workingSessionId == null) changed.putNull("sessionId"); else changed.put("sessionId", workingSessionId);
            changed.put("turnNo", turnNo);
            putOrigin(changed, origin);
            publish(userId, "changed", changed);
        } else if (request.getAttribute(BUSY_ATTR) instanceof String busySession) {
            publish(userId, "idle", sessionOf(busySession, origin));       // busy 였으나 변경 없이 끝남
        }
    }

    /**
     * [14] 한 탭에서 입력 중인 글을 다른 탭으로 발행
     *
     * <p>글은 전달만 하고 여기서 보관하지 않는다.
     */
    public void publishDraft(long userId, String sessionId, String text, HttpServletRequest request) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("sessionId", sessionId);
        n.put("text", text);
        putOrigin(n, originOf(request));
        publish(userId, "draft", n);
    }

    /**
     * [15] 세션 id 와 발신 탭 id 를 담은 이벤트 본문 생성
     */
    private static ObjectNode sessionOf(String sessionId, String origin) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("sessionId", sessionId);
        putOrigin(n, origin);
        return n;
    }

    /**
     * [16] 발신 탭 id 기록 (없으면 null 값)
     */
    private static void putOrigin(ObjectNode n, String origin) {
        if (origin == null) n.putNull("origin"); else n.put("origin", origin);
    }

    /**
     * [17] X-Client-Id 헤더에서 발신 탭 id 추출
     *
     * <p>영문, 숫자, 밑줄, 하이픈 1~64자만 허용하고 그 외는 무시.
     *
     * @return 유효하지 않거나 없으면 null
     */
    static String originOf(HttpServletRequest request) {
        String id = request.getHeader("X-Client-Id");
        return id != null && CLIENT_ID.matcher(id).matches() ? id : null;
    }

    /**
     * [18] 현재 스레드의 HTTP 요청 조회
     *
     * @return 요청 컨텍스트가 없으면 null
     */
    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }

    /**
     * [19] 현재 로그인 사용자 id 조회
     *
     * @return 비로그인이면 null
     */
    static Long currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser user ? user.id() : null;
    }
}
