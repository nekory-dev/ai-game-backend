package dev.abandoned.aigame.game.session.controller;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.service.ClientViewService;
import dev.abandoned.aigame.game.session.service.GalleryService;
import dev.abandoned.aigame.game.session.service.GameSessionService;
import dev.abandoned.aigame.game.session.service.NpcService;
import dev.abandoned.aigame.game.session.service.DevCharacterService;
import dev.abandoned.aigame.game.session.service.PromptViewService;
import dev.abandoned.aigame.game.session.service.TurnService;
import dev.abandoned.aigame.gemini.support.PromptCapture;
import dev.abandoned.aigame.security.AuthUser;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 게임 API. 브라우저는 게임 상태가 아닌 플레이어의 행동만 보내고, 가림 처리된 뷰를 응답으로 받는다. */
@RestController
@RequestMapping("/api/game/sessions")
public class GameController {

    private final GameSessionService sessions;
    private final TurnService turns;
    private final NpcService npcs;
    private final GalleryService gallery;
    private final PromptViewService promptViews;
    private final DevCharacterService devCharacters;

    public GameController(GameSessionService sessions, TurnService turns, NpcService npcs, GalleryService gallery,
                          PromptViewService promptViews, DevCharacterService devCharacters) {
        this.sessions = sessions;
        this.turns = turns;
        this.npcs = npcs;
        this.gallery = gallery;
        this.promptViews = promptViews;
        this.devCharacters = devCharacters;
    }

    public record PromoteRequest(String npcName) {}
    public record NpcRequest(JsonNode profile) {}

    /**
     * 플레이어 입력 요청. 브라우저로부터 게임에 대한 다른 값은 받지 않는다.
     *
     * @param stage "narrative" 면 스토리 패스 후 중단 (이후 .../status 호출), 그 외에는 턴 전체 진행
     */
    public record TurnRequest(String message, String stage) {}

    public record ChoiceRequest(String value) {}

    /**
     * [1] POST /api/game/sessions : 새 게임 생성
     *
     * 본문 {profile, relationships?}. relationships 는 커스텀 캐릭터일 때만 읽는다.
     *
     * @return 201 Created + 전체 뷰
     */
    @PostMapping
    ResponseEntity<ObjectNode> create(@AuthenticationPrincipal AuthUser user, @RequestBody JsonNode body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(noStore()).body(sessions.create(user.id(), body.get("profile"), body.get("relationships")));
    }

    /**
     * [2] GET /api/game/sessions/{id} : 게임 전체 뷰 조회
     */
    @GetMapping("/{id}")
    ResponseEntity<ObjectNode> view(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(noStore()).body(sessions.view(user.id(), id));
    }

    /**
     * [3] GET /api/game/sessions/{id}/export : 다운로드용 로그 조회
     *
     * 메시지마다 해당 턴 종료 시점에 읽혔던 상태로 가린다 (토큰 포함).
     */
    @GetMapping("/{id}/export")
    ResponseEntity<ObjectNode> export(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(noStore()).body(sessions.export(user.id(), id));
    }

    /**
     * [4] GET /api/game/sessions/{id}/gallery : 해금 상태 반영 갤러리 조회
     *
     * 잠긴 타일에는 내용을 싣지 않는다.
     */
    @GetMapping("/{id}/gallery")
    ResponseEntity<ObjectNode> gallery(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        var session = sessions.load(user.id(), id);
        return ResponseEntity.ok().cacheControl(noStore()).body(gallery.gallery(session, GameState.parse(session.getState())));
    }

    /**
     * [5] GET /api/game/sessions/{id}/portraits/{token} : 숨김 캐릭터 초상화 조회
     *
     * 갤러리에 공개되기 전에는 사유와 무관하게 동일한 404 를 반환한다.
     *
     * @param token 초상화 접근 토큰
     */
    @GetMapping("/{id}/portraits/{token}")
    ResponseEntity<byte[]> portrait(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @PathVariable String token) {
        var session = sessions.load(user.id(), id);
        byte[] image = gallery.portrait(session, GameState.parse(session.getState()), token);
        return ResponseEntity.ok().cacheControl(noStore()).contentType(org.springframework.http.MediaType.IMAGE_JPEG).body(image);
    }

    /**
     * [6] POST /api/game/sessions/{id}/turn : 1턴 진행 (스토리, 새 상태, 발생한 팝업과 이벤트를 delta 로 반환)
     *
     * stage 가 "narrative" 면 스토리 패스 후 중단한다. delta 형식은 ClientViewService#delta 참조.
     */
    @PostMapping("/{id}/turn")
    ResponseEntity<ObjectNode> turn(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @RequestBody TurnRequest body) {
        return ResponseEntity.ok().cacheControl(noStore()).body(withCapture(user, () -> turns.play(user.id(), id, body.message(), "narrative".equals(body.stage()))));
    }

    /**
     * [5-1] POST /api/game/sessions/{id}/choice : 선택 대기 중인 부탁에 수락(ACCEPT) 또는 거절(DECLINE)
     *
     * 선택이 확정된 뒤 결과 장면 1턴을 진행해 델타 뷰를 돌려준다 (크레딧 차감 없음). 선택할 항목이 없으면 409.
     */
    @PostMapping("/{id}/choice")
    ResponseEntity<ObjectNode> choice(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @RequestBody ChoiceRequest body) {
        return ResponseEntity.ok().cacheControl(noStore()).body(withCapture(user, () -> turns.choose(user.id(), id, body == null ? null : body.value())));
    }

    /**
     * [6-1] 개발자 계정이면 모델 요청 원문 수집을 켜고 실행 (요청이 끝나면 반드시 해제)
     */
    private static ObjectNode withCapture(AuthUser user, Supplier<ObjectNode> action) {
        if (user.developer()) PromptCapture.start();
        try {
            return action.get();
        } finally {
            PromptCapture.clear();
        }
    }

    /**
     * [6-2] GET /api/game/sessions/{id}/messages/{seq}/prompts : 해당 턴에 모델로 보낸 텍스트와 입력 토큰 (관리자 전용)
     *
     * 관리자가 아니면 기록 유무와 상관없이 404.
     */
    @GetMapping("/{id}/messages/{seq}/prompts")
    ResponseEntity<ObjectNode> prompts(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @PathVariable int seq) {
        if (!user.developer()) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        return ResponseEntity.ok().cacheControl(noStore()).body(promptViews.view(user.id(), id, seq));
    }

    /**
     * [6-3] GET /api/game/sessions/{id}/dev/characters : 인물별 공개 설정과 AI 전용 비밀 설정 (관리자 전용)
     *
     * 관리자가 아니면 404.
     */
    @GetMapping("/{id}/dev/characters")
    ResponseEntity<ObjectNode> devCharacters(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        if (!user.developer()) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        return ResponseEntity.ok().cacheControl(noStore()).body(devCharacters.view(user.id(), id));
    }

    /**
     * [7] POST /api/game/sessions/{id}/status : 스토리 패스 후 중단된 턴의 상태 패스 수행
     */
    @PostMapping("/{id}/status")
    ResponseEntity<ObjectNode> completeStatus(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(noStore()).body(withCapture(user, () -> turns.completeStatus(user.id(), id)));
    }

    /**
     * [8] POST /api/game/sessions/{id}/retry-status : 실패한 상태 패스 재시도
     */
    @PostMapping("/{id}/retry-status")
    ResponseEntity<ObjectNode> retryStatus(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(noStore()).body(withCapture(user, () -> turns.retryStatus(user.id(), id)));
    }

    /**
     * [9] POST /api/game/sessions/{id}/skip-status : 실패한 상태 패스 건너뛰기
     */
    @PostMapping("/{id}/skip-status")
    ResponseEntity<ObjectNode> skipStatus(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(noStore()).body(turns.skipStatus(user.id(), id));
    }

    // ------------------------------------------------------------------ 진행 중인 게임

    /**
     * [10] DELETE /api/game/sessions/{id} : 진행 중인 게임 종료 (저장 슬롯 세션은 409)
     *
     * @return {ok: true}
     */
    @DeleteMapping("/{id}")
    ResponseEntity<java.util.Map<String, Boolean>> end(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        sessions.delete(user.id(), id);
        return ResponseEntity.ok(java.util.Map.of("ok", true));
    }

    // ------------------------------------------------------------------ 캐릭터

    /**
     * [11] POST /api/game/sessions/{id}/npcs/promote : NPC 를 코어 캐릭터로 승격
     */
    @PostMapping("/{id}/npcs/promote")
    ResponseEntity<ObjectNode> promote(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @RequestBody PromoteRequest body) {
        return ResponseEntity.ok().cacheControl(noStore()).body(npcs.promote(user.id(), id, body.npcName()));
    }

    /**
     * [12] POST /api/game/sessions/{id}/npcs : 커스텀 NPC 추가
     */
    @PostMapping("/{id}/npcs")
    ResponseEntity<ObjectNode> addNpc(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @RequestBody NpcRequest body) {
        return ResponseEntity.ok().cacheControl(noStore()).body(npcs.addCustom(user.id(), id, body.profile()));
    }

    /**
     * [13] DELETE /api/game/sessions/{id}/npcs?name= : NPC 기억에서 삭제
     *
     * @param name 삭제할 NPC 이름
     */
    @DeleteMapping("/{id}/npcs")
    ResponseEntity<ObjectNode> forgetNpc(@AuthenticationPrincipal AuthUser user, @PathVariable String id, @RequestParam String name) {
        return ResponseEntity.ok().cacheControl(noStore()).body(npcs.forget(user.id(), id, name));
    }

    /**
     * [14] 응답 캐시 금지 헤더 (no-store, private)
     *
     * 스포일러가 담긴 응답은 브라우저나 프록시에 보관되면 안 된다. 해금 후 다음 조회에서는 더 많이 보인다.
     */
    static org.springframework.http.CacheControl noStore() {
        return org.springframework.http.CacheControl.noStore().cachePrivate();
    }
}
