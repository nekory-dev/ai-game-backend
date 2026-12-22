package dev.abandoned.aigame.game.session.support;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.sync.SessionEvents;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 게임 세션별 동시 변경 차단. 턴 등 변경 작업 중 같은 게임의 두 번째 요청은 대기 없이 즉시 거절.
 * 메모리 기반이라 서버 인스턴스 1대 범위만 보호. 인스턴스 간 갱신 유실은 세션 version 컬럼이 방지.
 */
@Component
public class SessionGuard {

    private final ConcurrentHashMap<String, Boolean> inFlight = new ConcurrentHashMap<>();
    private static final String BUSY_CODE = "SESSION_BUSY";

    private final SessionEvents events;
    private final BusyTextService busyTexts;

    public SessionGuard(SessionEvents events, BusyTextService busyTexts) {
        this.events = events;
        this.busyTexts = busyTexts;
    }

    /**
     * [1] 세션 단위 단독 실행
     *
     * 실행 중이면 대기 없이 거절. 락 선점에 성공한 요청만 다른 기기에 busy 이벤트 전파.
     *
     * @param sessionId 대상 게임 세션 ID
     * @param action 단독 실행할 작업
     * @return action 결과
     * @throws ApiException 같은 세션이 이미 처리 중이면 409 CONFLICT (code SESSION_BUSY, 문구는 모드별)
     */
    public <T> T run(String sessionId, Supplier<T> action) {
        if (inFlight.putIfAbsent(sessionId, Boolean.TRUE) != null) {
            throw new ApiException(HttpStatus.CONFLICT, busyTexts.forSession(sessionId), BUSY_CODE);
        }
        try {
            events.busy(sessionId);
            return action.get();
        } finally {
            inFlight.remove(sessionId);
        }
    }

    /**
     * [2] 여러 세션 일괄 선점 후 단독 실행 (불러오기, 되감기, 종료, 새 게임의 진행 게임 삭제 구간)
     *
     * 하나라도 처리 중이면 이미 선점한 것을 모두 풀고 즉시 거절. 작업이 끝날 때까지 선점을 유지해 삭제 중 새 턴 시작을 차단.
     * 턴이 아니므로 busy 이벤트는 발행하지 않음.
     *
     * @param sessionIds 선점 대상 세션 ID 목록 (비어 있으면 바로 실행)
     * @param action 단독 실행할 작업
     * @return action 결과
     * @throws ApiException 대상 중 처리 중인 세션이 있으면 409 CONFLICT (code SESSION_BUSY, 문구는 처리 중인 세션의 모드별)
     */
    public <T> T runExclusive(Collection<String> sessionIds, Supplier<T> action) {
        List<String> held = new ArrayList<>();
        try {
            for (String id : new LinkedHashSet<>(sessionIds)) {
                if (inFlight.putIfAbsent(id, Boolean.TRUE) != null) {
                    throw new ApiException(HttpStatus.CONFLICT, busyTexts.forSession(id), BUSY_CODE);
                }
                held.add(id);
            }
            return action.get();
        } finally {
            held.forEach(inFlight::remove);
        }
    }
}
