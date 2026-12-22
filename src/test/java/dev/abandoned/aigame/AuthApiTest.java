package dev.abandoned.aigame;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import dev.abandoned.aigame.support.ApiTestBase;

import jakarta.servlet.http.Cookie;

/** 인증 API(/api/auth) 및 공통 보안 동작 검증: 가입, 로그인 쿠키, 계정 삭제, 404 JSON, 보안 헤더, CORS. */
class AuthApiTest extends ApiTestBase {

    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    /** [1] health 는 공개, 게임 API 와 /api/auth/me 는 인증 필요(401) */
    @Test
    void healthIsPublicAndGameApisRequireAuth() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
        mvc.perform(get("/api/health/key")).andExpect(status().isOk()).andExpect(jsonPath("$.hasKey").isBoolean());
        mvc.perform(get("/api/saves")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Authentication required."));
        mvc.perform(get("/api/vectors")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/gemini/embed").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    /** [2] 가입 입력 검증: 필드 오류, 빈 본문, 깨진 JSON, 잘못된 Content-Type 모두 400 */
    @Test
    void registerValidatesInput() throws Exception {
        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", "bad", "password", "short")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", allOf(containsString("email: "), containsString("password: "), containsString("; "))));
        mvc.perform(jsonBody(post("/api/auth/register"), "{}")).andExpect(status().isBadRequest());
        mvc.perform(jsonBody(post("/api/auth/register"), "{not json")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid JSON."));
        mvc.perform(post("/api/auth/register").contentType(MediaType.TEXT_PLAIN).content("x")).andExpect(status().isBadRequest());
    }

    /** [3] 가입 시 이메일 정규화(공백 제거, 소문자), 인증 전 쿠키 미발급, 대소문자만 다른 중복 가입 409 */
    @Test
    void registerNormalizesEmailAndSetsNoSessionUntilVerified() throws Exception {
        var res = mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", "  Mixed.Case@Example.COM ", "password", "password123")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value("mixed.case@example.com"))
                .andExpect(jsonPath("$.user.role").value("player"))
                .andExpect(jsonPath("$.user.id").isNumber())
                .andExpect(jsonPath("$.verificationRequired").value(true))
                .andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(res.getHeader("Set-Cookie")).isNull();

        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", "MIXED.case@example.com", "password", "password123")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("이미 등록된 이메일입니다."));
    }

    /** [4] 로그인 쿠키 속성: HttpOnly, SameSite=Lax, Path=/, 30일 Max-Age, 비운영 환경이라 Secure 없음 */
    @Test
    void loginSetsHardenedCookie() throws Exception {
        String email = uniqueEmail();
        register(email);
        var res = mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "password123")))
                .andExpect(status().isOk()).andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(res.getHeader("Set-Cookie"))
                .startsWith("cp_token=").contains("HttpOnly").contains("SameSite=Lax").contains("Path=/")
                .contains("Max-Age=" + 30 * 24 * 3600).doesNotContain("Secure");
    }

    /** [5] 잘못된 비밀번호와 없는 계정은 401, 대문자 이메일 로그인 후 쿠키로 /me 조회 */
    @Test
    void loginAndMe() throws Exception {
        String email = uniqueEmail();
        register(email);
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "wrongpass1")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("이메일 또는 비밀번호가 올바르지 않습니다."));
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", "nobody@example.com", "password", "password123")))
                .andExpect(status().isUnauthorized());
        var res = mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email.toUpperCase(), "password", "password123")))
                .andExpect(status().isOk()).andReturn().getResponse();
        mvc.perform(get("/api/auth/me").cookie(res.getCookie("cp_token")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.email").value(email));
    }

    /** [6] 위조 쿠키는 보호 경로에서만 세션 만료 401, 공개 경로와 로그인에는 영향 없음 */
    @Test
    void invalidOrForgedCookieIsSessionExpiredOnlyOnProtectedRoutes() throws Exception {
        mvc.perform(get("/api/saves").cookie(new Cookie("cp_token", "garbage")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Session expired. Please log in again."));
        mvc.perform(get("/api/health").cookie(new Cookie("cp_token", "garbage"))).andExpect(status().isOk());
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", "x@example.com", "password", "password123"))
                .cookie(new Cookie("cp_token", "garbage"))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("이메일 또는 비밀번호가 올바르지 않습니다."));
    }

    /** [7] 로그아웃 시 쿠키 만료(Max-Age=0) 응답 (쿠키 없이 호출해도 같은 응답) */
    @Test
    void logoutClearsCookie() throws Exception {
        var res = mvc.perform(post("/api/auth/logout")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true)).andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(res.getHeader("Set-Cookie")).contains("Max-Age=0").contains("HttpOnly");
    }

    /** [8] 계정 삭제 시 본인의 세이브와 벡터만 연쇄 삭제, 다른 사용자 데이터 유지, 재로그인 불가 */
    @Test
    void deletingAccountCascadesSavesAndVectors() throws Exception {
        var s = newUser();
        as(s, jsonBody(put("/api/saves/1"), Map.of("data", "{\"a\":1}"))).andExpect(status().isOk());
        as(s, jsonBody(post("/api/vectors"), Map.of("id", "1", "gameId", "g", "role", "turn", "content", "c",
                "embedding", java.util.List.of(1, 0, 0), "timestamp", 1))).andExpect(status().isOk());

        var other = newUser();
        as(other, jsonBody(put("/api/saves/1"), Map.of("data", "{\"b\":2}"))).andExpect(status().isOk());

        long deletedId = jdbc.queryForObject("select id from users where email = ?", Long.class, s.email());
        as(s, delete("/api/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        // 계정과 함께 세션도 삭제되므로 기존 쿠키는 만료 응답 401
        as(s, get("/api/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Session expired. Please log in again."));
        // 세션이 지워져 API 로는 확인할 수 없으므로 DB 로 직접 확인
        for (String table : new String[] {"saves", "vectors", "user_session"}) {
            org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, deletedId))
                    .as(table).isZero();
        }
        as(other, get("/api/saves")).andExpect(jsonPath("$.saves", hasSize(1)));
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", s.email(), "password", "password123")))
                .andExpect(status().isUnauthorized());
    }

    /** [9] 존재하지 않는 /api 경로와 미지원 메서드는 JSON 404 */
    @Test
    void unknownApiPathsAre404Json() throws Exception {
        mvc.perform(get("/api/nope")).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Not found."));
        mvc.perform(delete("/api/health")).andExpect(status().isNotFound());
    }

    /** [10] 보안 헤더(nosniff, X-Frame-Options DENY, no-referrer) 존재, X-Powered-By 없음 */
    @Test
    void securityHeadersPresent() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist("X-Powered-By"));
    }

    /** [11] CORS 는 설정된 origin 만 자격 증명과 함께 허용, 그 외 origin 은 403 */
    @Test
    void corsAllowsConfiguredOriginWithCredentials() throws Exception {
        mvc.perform(options("/api/saves").header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "PUT"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mvc.perform(options("/api/saves").header("Origin", "http://evil.example")
                        .header("Access-Control-Request-Method", "PUT"))
                .andExpect(status().isForbidden());
    }
}
