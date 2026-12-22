package dev.abandoned.aigame.gemini.controller;

import dev.abandoned.aigame.gemini.exception.GeminiFailure;
import dev.abandoned.aigame.gemini.service.GeminiService;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 무상태 Gemini 레거시 라우트. 요청에서 게임 상태 전체를 받으므로 비밀이 모두 해금된 상태를 임의로 넘길 수 있다.
 * 실제 게임은 세션 API(/api/game)로 동작하며, 이 라우트는 {@code app.legacy-gemini-api=true} 일 때만 켜진다 (테스트에서 활성화).
 *
 * <p>{@link GeminiService} 의 HTTP 어댑터. 요청/응답 형태는 원본 Express 라우트와 동일.
 * 클라이언트가 게임 상태 전체를 보내므로 본문은 의도적으로 타입 없이 받는다.
 * 실패 응답은 GeminiFailure 로 매핑되지 않으면 원본 Node 서버처럼 500 {"error": message}.
 */
@RestController
@RequestMapping("/api/gemini")
@ConditionalOnProperty(name = "app.legacy-gemini-api", havingValue = "true")
public class GeminiController {
    private static final Logger log = LoggerFactory.getLogger(GeminiController.class);

    private final GeminiService service;

    public GeminiController(GeminiService service) { this.service = service; }

    /** 라우트 본문 실행 단위 (예외 허용) */
    private interface Action { Object run() throws Exception; }

    /**
     * [1] 라우트 공통 실행 및 예외 응답 변환
     *
     * 성공 시 200, Gemini 오류는 GeminiFailure 상태/코드, 그 외는 500 반환.
     *
     * @param label 로그용 라우트 이름
     */
    private ResponseEntity<?> handle(String label, Action action) {
        try {
            return ResponseEntity.ok(action.run());
        } catch (Exception e) {
            log.error("{} Error", label, e);
            GeminiFailure failure = GeminiFailure.of(e);
            if (failure != null) {
                return ResponseEntity.status(failure.status()).body(Map.of("error", failure.message(), "code", failure.code()));
            }
            String message = e.getMessage() != null ? e.getMessage() : e.toString();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", message));
        }
    }

    /** [2] 본문 null 방어 (null 이면 MissingNode) */
    private static JsonNode b(JsonNode body) { return body == null ? tools.jackson.databind.node.MissingNode.getInstance() : body; }

    /** [3] 플래그 조회 (JS 동작 재현: 필드가 없으면 false, 있으면 값 그대로) */
    private static JsonNode flag(JsonNode body, String key) {
        JsonNode n = b(body).path(key);
        return n.isMissingNode() ? tools.jackson.databind.node.BooleanNode.FALSE : n;
    }

    /** [4] seenMilestones 중 문자열 항목만 추출 */
    private static List<String> seen(JsonNode body) {
        List<String> l = new java.util.ArrayList<>();
        JsonNode n = b(body).path("seenMilestones");
        if (n.isArray()) for (JsonNode e : n) if (e.isString()) l.add(e.stringValue());
        return l;
    }

    /** [5] POST /api/gemini/analyze : 사용자 정의 캐릭터 분석 */
    @PostMapping("/analyze")
    public ResponseEntity<?> analyze(@RequestBody(required = false) JsonNode body) {
        return handle("Analyze", () -> service.analyzeCustomCharacter(b(body).path("profile"), b(body).path("playerProfile"), b(body).path("allCoreData")));
    }

    /** [6] POST /api/gemini/promote : NPC 의 핵심 캐릭터 승격 */
    @PostMapping("/promote")
    public ResponseEntity<?> promote(@RequestBody(required = false) JsonNode body) {
        return handle("Promote", () -> service.promoteNPCToCore(b(body).path("npcName"), b(body).path("playerProfile"), b(body).path("currentStatus"), b(body).path("allCoreData")));
    }

    /** [7] POST /api/gemini/init : 채팅 초기화 (이스터에그/마일스톤 상태 반영) */
    @PostMapping("/init")
    public ResponseEntity<?> init(@RequestBody(required = false) JsonNode body) {
        return handle("Init", () -> service.initializeChat(b(body).path("profile"), flag(body, "isEasterEggActive"), flag(body, "isRowanEasterEggActive"), seen(body)));
    }

    /** [8] POST /api/gemini/chat-narrative : 서사 응답 생성 */
    @PostMapping("/chat-narrative")
    public ResponseEntity<?> chatNarrative(@RequestBody(required = false) JsonNode body) {
        return handle("Chat Narrative", () -> service.sendMessageNarrative(b(body)));
    }

    /** [9] POST /api/gemini/embed : 텍스트 임베딩 생성 */
    @PostMapping("/embed")
    public ResponseEntity<?> embed(@RequestBody(required = false) JsonNode body) {
        return handle("Embed", () -> Map.of("embedding", service.generateEmbedding(b(body).path("text").asString())));
    }

    /** [10] POST /api/gemini/chat-status : 상태 응답 생성 */
    @PostMapping("/chat-status")
    public ResponseEntity<?> chatStatus(@RequestBody(required = false) JsonNode body) {
        return handle("Chat Status", () -> service.sendMessageStatus(b(body)));
    }

    /** [11] POST /api/gemini/retry-status : 상태 응답 재시도 */
    @PostMapping("/retry-status")
    public ResponseEntity<?> retryStatus(@RequestBody(required = false) JsonNode body) {
        return handle("Retry Status", () -> service.retryStatus(b(body)));
    }

    /** [12] POST /api/gemini/compress : 로그 요약 압축 */
    @PostMapping("/compress")
    public ResponseEntity<?> compress(@RequestBody(required = false) JsonNode body) {
        return handle("Compress", () -> Map.of("summary", service.summarizeLogs(b(body).path("logs"))));
    }
}
