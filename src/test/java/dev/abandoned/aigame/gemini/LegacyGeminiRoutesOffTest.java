package dev.abandoned.aigame.gemini;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.support.ApiTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 레거시 stateless Gemini 경로 차단 검증: 요청이 싣고 온 게임 상태를 그대로 신뢰하는 경로이므로 일반 배포에서는 꺼둘 것. */
@TestPropertySource(properties = {"app.legacy-gemini-api=false", "GEMINI_API_KEY=", "API_KEY=", "GOOGLE_API_KEY="})
class LegacyGeminiRoutesOffTest extends ApiTestBase {

    /** [1] 클라이언트가 게임 상태를 넘기는 경로 8종이 모두 404 */
    @Test
    void routesThatTakeTheGameStateFromTheClientDoNotExist() throws Exception {
        Session u = register(uniqueEmail());
        for (String route : new String[] {"chat-narrative", "chat-status", "retry-status", "init", "analyze", "promote", "compress", "embed"}) {
            as(u, jsonBody(post("/api/gemini/" + route), Map.of("seenMilestones", new String[] {"ECHO_REVEALED"}))).andExpect(status().isNotFound());
        }
    }

    /** [2] 캐시 목록 경로(/api/gemini/caches)는 관리 도구용으로 유지 */
    @Test
    void theCacheListingStaysForAdminTools() throws Exception {
        Session u = register(uniqueEmail());
        as(u, jsonBody(post("/api/gemini/caches"), "{}")).andExpect(status().isOk());
    }
}
