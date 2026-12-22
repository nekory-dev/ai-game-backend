package dev.abandoned.aigame.game.sync;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 다른 기기의 변경을 알리는 SSE 스트림과 입력 중 초안 전달 API. 이벤트는 로그인한 본인 것만 전달한다. */
@RestController
@RequestMapping("/api/game")
public class SyncController {

    private final SessionEvents events;
    private final GameSessionRepository sessions;
    private final DraftStore drafts;

    public SyncController(SessionEvents events, GameSessionRepository sessions, DraftStore drafts) {
        this.events = events;
        this.sessions = sessions;
        this.drafts = drafts;
    }

    /** 초안 요청 본문. 디버그 로그에 본문이 찍히지 않도록 toString 에서 글자 수만 노출. */
    public record DraftRequest(String text) {
        /**
         * [1] 본문 대신 글자 수만 출력
         */
        @Override public String toString() { return "DraftRequest[" + (text == null ? 0 : text.length()) + " chars]"; }
    }

    /**
     * [1] PUT /api/game/sessions/{id}/draft 입력 중 초안을 다른 기기로 전달
     *
     * <p>게임 변경이 아니다: 최신 글만 메모리에 두고 로그와 busy/changed 이벤트는 없다.
     * 150ms 이내 갱신은 204 로 응답하고 버린다. 빈 글(삭제)은 늦은 초안에 추월당하지 않도록 절대 버리지 않는다.
     *
     * @param id 진행 중 게임 세션 id (저장 슬롯 제외)
     * @return 204 No Content
     * @throws ApiException 글 누락 또는 4000자 초과 시 400, 본인의 진행 중 게임이 아니면 404
     */
    @PutMapping("/sessions/{id}/draft")
    ResponseEntity<Void> draft(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @RequestBody DraftRequest body, HttpServletRequest request) {
        String text = body == null ? null : body.text();
        if (text == null) throw new ApiException(HttpStatus.BAD_REQUEST, "text: Required");
        if (text.length() > DraftStore.MAX_LENGTH) throw new ApiException(HttpStatus.BAD_REQUEST, "text: Too big: expected string to have <=" + DraftStore.MAX_LENGTH + " characters");
        if (!text.isEmpty() && drafts.isTooSoon(user.id(), id)) return ResponseEntity.noContent().build();
        GameSession session = sessions.findByIdAndUserId(id, user.id()).filter(s -> s.getSlot() == null)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Game not found."));
        drafts.put(user.id(), session.getId(), text);
        events.publishDraft(user.id(), session.getId(), text, request);
        return ResponseEntity.noContent().build();
    }

    /**
     * [2] GET /api/game/events SSE 스트림 개설
     *
     * <p>첫 hello 이벤트에 현재 진행 중 세션 id, 턴 번호, 초안을 실어 재접속한 탭이 놓친 변경을 알 수 있게 한다.
     */
    @GetMapping(path = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@AuthenticationPrincipal AuthUser user, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");               // 앞단 프록시의 이벤트 버퍼링 방지
        List<GameSession> working = sessions.findWorking(user.id());
        ObjectNode hello = JsonNodeFactory.instance.objectNode();
        if (working.isEmpty()) hello.putNull("sessionId"); else hello.put("sessionId", working.get(0).getId());
        hello.put("turnNo", working.isEmpty() ? 0 : working.get(0).getTurnNo());
        String draft = working.isEmpty() ? null : drafts.get(user.id(), working.get(0).getId());
        if (draft == null) hello.putNull("draft"); else hello.put("draft", draft);
        return events.open(user.id(), hello);
    }
}
