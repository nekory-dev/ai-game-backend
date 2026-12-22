package dev.abandoned.aigame.health;

import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.abandoned.aigame.config.ApiKeyResolver;

/** 상태 점검 API (/api/health). 인증 불필요. 키 값은 노출하지 않고 설정 여부만 반환. 서버 시작 시각은 화면의 새 버전 감지에 쓴다. */
@RestController
@RequestMapping("/api/health")
public class HealthController {
    /** 이 서버 프로세스가 시작된 시각 (epoch millis). 재시작, 재배포 때마다 달라진다. */
    private static final long STARTED_AT = System.currentTimeMillis();

    private final ApiKeyResolver keys;

    public HealthController(ApiKeyResolver keys) {
        this.keys = keys;
    }

    /**
     * [1] GET /api/health - 서버 생존 확인과 서버 시작 시각 조회
     *
     * 화면은 이 시각이 이전 조회와 달라지면 새 버전이 배포된 것으로 보고 새로고침을 안내한다. 캐시하지 않는다.
     *
     * @return {"status": "ok", "startedAt": 서버 시작 시각(epoch millis)}
     */
    @GetMapping
    ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "ok", "startedAt", STARTED_AT));
    }

    /**
     * [2] GET /api/health/key - Gemini API 키 설정 여부 조회
     *
     * @return {"hasKey": true/false}
     */
    @GetMapping("/key")
    Map<String, Boolean> key() {
        return Map.of("hasKey", keys.hasKey());
    }
}
