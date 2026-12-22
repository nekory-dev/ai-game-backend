package dev.abandoned.aigame;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import dev.abandoned.aigame.support.ApiTestBase;

/**
 * 요청 빈도 제한 검증: 인증 경로는 IP 별 15분 창, AI 경로는 분당 한도 적용.
 * 한도는 {@code @TestPropertySource} 로 낮춰서 사용.
 */
@TestPropertySource(properties = {"app.rate-limit.auth-per-15-min=3", "app.rate-limit.ai-per-min=2"})
class RateLimitTest extends ApiTestBase {

    /** [1] 로그인 3회 실패 후 4번째 요청 429 + Retry-After, 다른 IP 와 다른 경로는 영향 없음 */
    @Test
    void authRoutesAreLimitedPerIp() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", "x@example.com", "password", "password123")))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", "x@example.com", "password", "password123")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").value("Too many attempts. Try again later."));
        // 클라이언트 IP 별로 창이 분리되고, 제한 대상이 아닌 경로는 영향 없음
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", "x@example.com", "password", "password123"))
                .with(r -> { r.setRemoteAddr("10.9.9.9"); return r; })).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    /** [2] AI 경로 분당 2회 초과 시 429 */
    @Test
    void aiRoutesAreLimited() throws Exception {
        // 제한 필터가 인증보다 먼저 실행되므로 미인증 호출도 횟수에 포함
        for (int i = 0; i < 2; i++) mvc.perform(post("/api/gemini/compress")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/gemini/compress")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("Too many requests. Slow down."));
    }
}
