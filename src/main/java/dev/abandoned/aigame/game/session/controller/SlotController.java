package dev.abandoned.aigame.game.session.controller;

import dev.abandoned.aigame.game.session.service.CatalogService;
import dev.abandoned.aigame.game.session.service.GameSessionService;
import dev.abandoned.aigame.game.session.service.ProgressService;
import dev.abandoned.aigame.game.session.service.SlotService;
import dev.abandoned.aigame.security.AuthUser;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 세이브 슬롯(1~10), 자동 저장(-1), 마지막 플레이 게임 API. 경로 접두사 /api/game. */
@RestController
@RequestMapping("/api/game")
public class SlotController {

    public record SaveRequest(String sessionId) {}

    private final SlotService slots;
    private final GameSessionService sessions;
    private final ProgressService progress;
    private final CatalogService catalog;
    private final dev.abandoned.aigame.ui.UiTextService texts;

    public SlotController(SlotService slots, GameSessionService sessions, ProgressService progress, CatalogService catalog, dev.abandoned.aigame.ui.UiTextService texts) {
        this.slots = slots;
        this.sessions = sessions;
        this.progress = progress;
        this.catalog = catalog;
        this.texts = texts;
    }

    /**
     * [1] GET /api/game/catalog: 계정에 공개된 플레이어블 캐릭터, 등장인물, 공개 로어 조회 (lang 이 있으면 그 언어의 데이터, 지원하지 않으면 한국어)
     */
    @GetMapping("/catalog")
    ResponseEntity<ObjectNode> catalog(@AuthenticationPrincipal AuthUser user, @org.springframework.web.bind.annotation.RequestParam(name = "lang", required = false) String lang) {
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(catalog.catalog(user.id(), texts.resolve(lang)));
    }

    /**
     * [2] GET /api/game/progress: Noa 최고 호감도와 이스터에그 해금 현황 조회 (해금된 모드의 타이틀 문구 texts 포함)
     */
    @GetMapping("/progress")
    ResponseEntity<ObjectNode> progress(@AuthenticationPrincipal AuthUser user, @org.springframework.web.bind.annotation.RequestParam(name = "lang", required = false) String lang) {
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(progress.progressWithTexts(user.id(), lang, user.developer()));
    }

    /**
     * [2-0] GET /api/game/title-art: 모자이크 없는 시작 화면 그림 (선택할 수 있는 계정만, 아니면 404)
     *
     * variant: poster(기본), indoor, live2d(영상 전의 정지 화면). layout=wide 면 가로 화면용, 없거나 다른 값이면 세로 화면용.
     */
    @GetMapping("/title-art")
    ResponseEntity<byte[]> titleArt(@AuthenticationPrincipal AuthUser user,
                                    @org.springframework.web.bind.annotation.RequestParam(name = "variant", required = false) String variant,
                                    @org.springframework.web.bind.annotation.RequestParam(name = "layout", required = false) String layout) {
        return ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.parseMediaType("image/webp"))
                .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofHours(12)).cachePrivate())
                .body(progress.titleArt(user.id(), variant, layout));
    }

    /**
     * [2-0-1] GET /api/game/title-video: 라이브2D 영상 (라이브2D 를 선택할 수 있는 계정만, 아니면 404)
     *
     * Range 요청(부분 재생, 모바일 브라우저)은 Resource 응답으로 처리된다.
     */
    @GetMapping("/title-video")
    ResponseEntity<org.springframework.core.io.Resource> titleVideo(@AuthenticationPrincipal AuthUser user,
                                    @org.springframework.web.bind.annotation.RequestParam(name = "layout", required = false) String layout) {
        return ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.parseMediaType("video/mp4"))
                .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofHours(12)).cachePrivate())
                .body(progress.titleVideo(user.id(), layout));
    }

    /** 시작 화면 종류 선택 요청. */
    public record SplashRequest(String variant) {}

    /**
     * [2-0-2] PUT /api/game/progress/splash: 시작 화면 종류 선택
     *
     * 선택할 수 있는 종류만 고를 수 있다 (알 수 없는 값과 잠긴 종류는 같은 400). 선택 뒤의 진행 응답을 그대로 돌려준다.
     */
    @PutMapping("/progress/splash")
    ResponseEntity<ObjectNode> chooseSplash(@AuthenticationPrincipal AuthUser user, @RequestBody SplashRequest body,
                                            @org.springframework.web.bind.annotation.RequestParam(name = "lang", required = false) String lang) {
        progress.chooseSplashVariant(user.id(), body == null ? null : body.variant());
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(progress.progressWithTexts(user.id(), lang, user.developer()));
    }

    /** 타이틀 테마 선택 요청. */
    public record ThemeRequest(String theme) {}

    /**
     * [2-1] PUT /api/game/progress/theme: 타이틀 테마 선택
     *
     * 해금한 테마와 기본만 선택할 수 있다 (알 수 없는 값과 해금하지 않은 테마는 같은 400). 선택 뒤의 진행 응답을 그대로 돌려준다.
     */
    @PutMapping("/progress/theme")
    ResponseEntity<ObjectNode> chooseTheme(@AuthenticationPrincipal AuthUser user, @RequestBody ThemeRequest body,
                                           @org.springframework.web.bind.annotation.RequestParam(name = "lang", required = false) String lang) {
        progress.chooseTitleTheme(user.id(), body == null ? null : body.theme());
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(progress.progressWithTexts(user.id(), lang, user.developer()));
    }

    /**
     * [3] GET /api/game/slots: 계정의 슬롯 목록 조회
     */
    @GetMapping("/slots")
    ResponseEntity<ArrayNode> list(@AuthenticationPrincipal AuthUser user) {
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(slots.list(user.id()));
    }

    /**
     * [4] PUT /api/game/slots/{slot}: 게임을 슬롯에 복사 저장
     *
     * @return 게임 로그에 추가된 안내 메시지
     */
    @PutMapping("/slots/{slot}")
    ResponseEntity<ObjectNode> save(@AuthenticationPrincipal AuthUser user, @PathVariable int slot, @RequestBody SaveRequest body) {
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(slots.save(user.id(), slot, body.sessionId()));
    }

    /**
     * [5] POST /api/game/slots/{slot}/load: 슬롯 저장본 불러오기
     */
    @PostMapping("/slots/{slot}/load")
    ResponseEntity<ObjectNode> load(@AuthenticationPrincipal AuthUser user, @PathVariable int slot) {
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(slots.load(user.id(), slot));
    }

    /**
     * [6] DELETE /api/game/slots/{slot}: 슬롯 삭제
     *
     * @return 성공 시 {"ok": true}
     */
    @DeleteMapping("/slots/{slot}")
    ResponseEntity<Map<String, Boolean>> delete(@AuthenticationPrincipal AuthUser user, @PathVariable int slot) {
        slots.delete(user.id(), slot);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * [7] GET /api/game/current: 마지막 플레이 게임 조회 (타이틀 화면 이어하기용)
     *
     * 게임이 없으면 404.
     */
    @GetMapping("/current")
    ResponseEntity<ObjectNode> current(@AuthenticationPrincipal AuthUser user) {
        return ResponseEntity.ok().cacheControl(GameController.noStore()).body(sessions.current(user.id()));
    }
}
