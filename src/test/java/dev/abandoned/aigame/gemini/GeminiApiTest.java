package dev.abandoned.aigame.gemini;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.support.ApiTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Gemini 엔드포인트를 전체 HTTP 스택(보안, 요청 제한, JSON 바인딩)으로 검증. 모델은 스텁 게이트웨이로 대체. */
@Import(GeminiApiTest.StubGateway.class)
@TestPropertySource(properties = {"GEMINI_API_KEY=", "API_KEY=", "GOOGLE_API_KEY="})
class GeminiApiTest extends ApiTestBase {

    /** 실제 Gemini 호출 대신 고정 응답을 돌려주는 게이트웨이 빈 등록. */
    @TestConfiguration
    static class StubGateway {
        /** [1] 고정 응답 스텁 게이트웨이 (@Primary 로 실제 게이트웨이 대체) */
        @Bean
        @Primary
        GeminiGateway stub() {
            return new GeminiGateway() {
                @Override public Response generateContent(String model, ArrayNode contents, ObjectNode config) {
                    return new Response(true, true, List.of(new ResponsePart("스텁 응답", false)), new Usage(1, 2, 3, 0));
                }
                @Override public CacheInfo createCache(String model, String displayName, String systemInstruction, String ttl) { return new CacheInfo("cachedContents/stub", displayName, model); }
                @Override public void updateCacheTtl(String name, String ttl) {}
                @Override public List<CacheInfo> listCaches() { return List.of(); }
                /** [1] 원본 캐시 목록 조회 차단 (관리자가 아니면 도달하면 안 됨) */
                @Override public JsonNode listCachesRaw() { throw new IllegalStateException("must not be reached for non-admins"); }
                /**
                 * [2] 임베딩 스텁
                 *
                 * 텍스트가 FAIL_{상태코드 3자리} 로 시작하면 해당 코드의 GeminiApiException 발생 (상세 메시지는 클라이언트에 노출 금지).
                 */
                @Override public List<Double> embed(String model, String text) {
                    if (text.startsWith("FAIL_")) throw new dev.abandoned.aigame.gemini.exception.GeminiApiException(Integer.parseInt(text.substring(5, 8)), "upstream detail that must not reach the client");
                    return List.of(0.5, -0.25);
                }
            };
        }
    }

    /** [1] 로그인 없이 embed 호출 시 401 */
    @Test
    void requiresLogin() throws Exception {
        mvc.perform(post("/api/gemini/embed").contentType("application/json").content("{\"text\":\"x\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("Authentication required."));
    }

    /** [2] embed 와 compress 가 게이트웨이 응답을 그대로 반영 */
    @Test
    void embedAndCompressGoThroughTheGateway() throws Exception {
        var u = newUser();
        as(u, jsonBody(post("/api/gemini/embed"), Map.of("text", "안녕"))).andExpect(status().isOk()).andExpect(jsonPath("$.embedding", contains(0.5, -0.25)));
        as(u, jsonBody(post("/api/gemini/compress"), Map.of("logs", List.of("<b>로그</b> 하나")))).andExpect(status().isOk()).andExpect(jsonPath("$.summary").value("스텁 응답"));
    }

    /** [3] chat-narrative 한 턴이 서술, 캐시 이름, 토큰 사용량까지 응답 */
    @Test
    void narrativeTurnWorksEndToEnd() throws Exception {
        var u = newUser();
        String profile = "{\"name\":\"Alex\",\"age\":\"22\",\"gender\":\"남성\",\"tier\":\"45 (용병)\",\"cyberware\":\"x\",\"background\":\"b\"}";
        String status = "{\"tier\":15,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\",\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[]}";
        String body = "{\"message\":\"안녕\",\"history\":[],\"profile\":" + profile + ",\"currentStatus\":" + status + ",\"coreData\":[],\"relationships\":[],\"tierOverrides\":{},"
                + "\"cacheNames\":{\"narrative\":null,\"status\":null},\"cacheHashes\":null,\"seenMilestones\":[]}";
        as(u, jsonBody(post("/api/gemini/chat-narrative"), body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.narrative").value("스텁 응답"))
                .andExpect(jsonPath("$.cacheName.narrative").value("cachedContents/stub"))
                .andExpect(jsonPath("$.usage.totalTokenCount").value(3));
    }

    /** [4] 필수 필드가 빠진 요청은 원본과 같은 메시지로 500 */
    @Test
    void errorsAreReportedAs500WithTheMessage() throws Exception {
        var u = newUser();
        as(u, jsonBody(post("/api/gemini/chat-narrative"), "{}")).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.error", containsString("Cannot read properties")));
    }

    /** [5] Gemini 오류 상태별 응답 상태와 code 매핑, 상세 메시지 비노출, 인증 오류는 로그아웃처럼 보이지 않게 502 */
    @Test
    void geminiFailuresKeepTheirMeaningAndNeverLookLikeALogout() throws Exception {
        var u = newUser();
        // Gemini 가 보낸 상태 -> 응답 상태, 응답 code
        record Case(int upstream, int status, String code) {}
        for (var c : List.of(new Case(429, 429, "GEMINI_RATE_LIMIT"), new Case(402, 402, "GEMINI_BILLING"),
                new Case(403, 502, "GEMINI_AUTH"), new Case(401, 502, "GEMINI_AUTH"), new Case(404, 502, "GEMINI_MODEL"),
                new Case(503, 503, "GEMINI_UNAVAILABLE"), new Case(400, 502, "GEMINI_ERROR"))) {
            as(u, jsonBody(post("/api/gemini/embed"), Map.of("text", "FAIL_" + c.upstream() + "_x")))
                    .andExpect(status().is(c.status()))
                    .andExpect(jsonPath("$.code").value(c.code()))
                    .andExpect(jsonPath("$.error", not(containsString("upstream detail"))));
        }
    }

    /** [6] 일반 사용자의 캐시 목록은 빈 배열 (원본 조회는 관리자 전용) */
    @Test
    void cacheListIsAdminOnly() throws Exception {
        var u = newUser();
        as(u, jsonBody(post("/api/gemini/caches"), "{}")).andExpect(status().isOk()).andExpect(jsonPath("$.caches", hasSize(0)));
    }
}
