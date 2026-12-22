package dev.abandoned.aigame.gemini.controller;

import dev.abandoned.aigame.gemini.exception.GeminiFailure;
import dev.abandoned.aigame.gemini.service.GeminiService;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Gemini 캐시 목록 개발자 도구 API. 항상 노출하되 관리자에게만 실제 목록을 응답. */
@RestController
@RequestMapping("/api/gemini")
public class GeminiCachesController {
    private static final Logger log = LoggerFactory.getLogger(GeminiCachesController.class);

    private final GeminiService service;

    public GeminiCachesController(GeminiService service) { this.service = service; }

    /**
     * [1] POST /api/gemini/caches : Gemini 캐시 목록 조회
     *
     * 캐시는 같은 API 키를 쓰는 모든 플레이어가 공유하므로 ROLE_ADMIN 만 조회 가능, 그 외는 빈 목록 반환.
     * Gemini 오류는 GeminiFailure 상태/코드로, 그 외는 500 으로 응답.
     */
    @PostMapping("/caches")
    public ResponseEntity<?> caches(Authentication authentication) {
        try {
            boolean admin = authentication != null && authentication.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
            return ResponseEntity.ok(Map.of("caches", admin ? service.listAllCaches() : List.<Object>of()));
        } catch (Exception e) {
            log.error("List Caches Error", e);
            GeminiFailure failure = GeminiFailure.of(e);
            if (failure != null) return ResponseEntity.status(failure.status()).body(Map.of("error", failure.message(), "code", failure.code()));
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }
}
