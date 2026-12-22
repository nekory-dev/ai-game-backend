package dev.abandoned.aigame.game.sync;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 플레이어가 입력 중인 글을 다른 기기로 넘기기 위한 임시 저장소. (사용자, 게임)별 최신 초안 하나만 메모리에 30분간 보관한다.
 * 단일 JVM 전제 (인스턴스 추가 시 공유 저장소 필요). 전송 전에는 게임 데이터가 아니므로 디스크나 로그에 절대 기록하지 않는다.
 */
@Component
public class DraftStore {
    public static final int MAX_LENGTH = 4000;
    static final int MAX_DRAFTS = 10_000;
    static final long TTL_MS = 30 * 60 * 1000L;
    static final long MIN_INTERVAL_MS = 150;

    private record Draft(String text, long at) {}

    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    @Autowired
    public DraftStore() {
        this(System::currentTimeMillis);
    }

    DraftStore(LongSupplier clockMillis) {
        this.clock = clockMillis;
    }

    private static String key(long userId, String sessionId) {
        return userId + ":" + sessionId;
    }

    /**
     * [1] 초안 갱신 과속 판정
     *
     * <p>직전 초안이 150ms 미만 전에 도착했으면 true. 호출자는 응답 없이 갱신을 버린다.
     */
    public boolean isTooSoon(long userId, String sessionId) {
        Draft last = drafts.get(key(userId, sessionId));
        return last != null && clock.getAsLong() - last.at() < MIN_INTERVAL_MS;
    }

    /**
     * [2] 초안 교체 (빈 문자열이면 삭제)
     *
     * <p>보관 한도(MAX_DRAFTS) 도달 시 만료분과 가장 오래된 초안부터 비운다.
     */
    public void put(long userId, String sessionId, String text) {
        if (text.isEmpty()) {
            drafts.remove(key(userId, sessionId));
            return;
        }
        if (drafts.size() >= MAX_DRAFTS) makeRoom();
        drafts.put(key(userId, sessionId), new Draft(text, clock.getAsLong()));
    }

    /**
     * [3] 최신 초안 조회
     *
     * <p>TTL 초과분은 이 시점에 삭제.
     *
     * @return 초안 없음 또는 만료 시 null
     */
    public String get(long userId, String sessionId) {
        String k = key(userId, sessionId);
        Draft d = drafts.get(k);
        if (d == null) return null;
        if (clock.getAsLong() - d.at() > TTL_MS) {
            drafts.remove(k, d);
            return null;
        }
        return d.text();
    }

    /**
     * [4] 사용자의 초안 전체 삭제
     *
     * <p>게임이 바뀌면 초안은 무효 (전송된 턴이 사용했거나 종료된 게임).
     */
    public void clearUser(long userId) {
        String prefix = userId + ":";
        drafts.keySet().removeIf(k -> k.startsWith(prefix));
    }

    int size() { return drafts.size(); }

    /**
     * [5] 만료 초안 정리 (5분 주기)
     */
    @Scheduled(fixedDelay = 5 * 60 * 1000L, initialDelay = 5 * 60 * 1000L)
    public void sweep() {
        long now = clock.getAsLong();
        drafts.values().removeIf(d -> now - d.at() > TTL_MS);
    }

    /**
     * [6] 보관 한도 초과 시 공간 확보
     *
     * <p>만료분을 먼저 비우고, 그래도 부족하면 가장 오래된 초안을 삭제.
     */
    private void makeRoom() {
        sweep();
        while (drafts.size() >= MAX_DRAFTS) {
            drafts.entrySet().stream().min(java.util.Comparator.comparingLong(e -> e.getValue().at()))
                    .ifPresent(e -> drafts.remove(e.getKey(), e.getValue()));
        }
    }
}
