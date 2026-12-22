package dev.abandoned.aigame.game.sync;

import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * /api/game 하위 요청의 완료 결과를 컨트롤러 수정 없이 사용자의 다른 탭용 이벤트로 변환한다.
 * POST/PUT/PATCH/DELETE 성공은 "changed", 게임을 busy 로 만들고 실패한 턴성 요청은 "idle".
 */
@Component
class SyncInterceptor implements HandlerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(SyncInterceptor.class);
    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final SessionEvents events;
    private final GameSessionRepository sessions;

    SyncInterceptor(SessionEvents events, GameSessionRepository sessions) {
        this.events = events;
        this.sessions = sessions;
    }

    /** 초안 요청 경로. 게임 변경이 아니므로 busy 도 changed 도 발행하지 않는다. */
    static final java.util.regex.Pattern DRAFT = java.util.regex.Pattern.compile("^/api/game/sessions/[^/]+/draft$");

    /**
     * [1] 요청 완료 후 이벤트 발행
     *
     * <p>변경 메서드만 대상, 초안 요청과 비로그인 요청 제외. 성공 시 진행 중 세션 id 와 턴 번호를 함께 전달한다.
     * 이벤트 발행 실패가 요청에 영향을 주면 안 되므로 예외는 삼킨다.
     */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (!MUTATING.contains(request.getMethod()) || DRAFT.matcher(request.getRequestURI()).matches()) return;
        try {
            Long userId = SessionEvents.currentUser();
            if (userId == null) return;
            boolean ok = ex == null && response.getStatus() >= 200 && response.getStatus() < 300;
            String working = null;
            int turnNo = 0;
            if (ok) {
                List<GameSession> list = sessions.findWorking(userId);
                if (!list.isEmpty()) { working = list.get(0).getId(); turnNo = list.get(0).getTurnNo(); }
            }
            events.finished(request, response.getStatus(), ex != null, userId, working, turnNo);
        } catch (RuntimeException e) {
            log.debug("No event for {} {}: {}", request.getMethod(), request.getRequestURI(), e.toString());   // 요청에 영향 금지
        }
    }
}
