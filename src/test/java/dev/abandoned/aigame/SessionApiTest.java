package dev.abandoned.aigame;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.security.SessionService;
import dev.abandoned.aigame.support.ApiTestBase;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 서버 저장 로그인 세션: 즉시 무효화, 만료, 상한, 해시 저장, 권한과 정지 반영 */
class SessionApiTest extends ApiTestBase {

    @Autowired JdbcTemplate jdbc;
    @Autowired SessionService sessions;

    private long idOf(String email) {
        return jdbc.queryForObject("select id from users where email = ?", Long.class, email);
    }

    private int rowsOf(long userId) {
        return jdbc.queryForObject("select count(*) from user_session where user_id = ?", Integer.class, userId);
    }

    private Session login(String email) throws Exception {
        var res = mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "password123")))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Session(res.getCookie("cp_token"), email);
    }

    /** [1] 로그아웃한 쿠키를 다시 보내면 거부된다 (JWT 시절에는 만료까지 통과하던 동작) */
    @Test
    void aLoggedOutCookieCannotBeReplayed() throws Exception {
        var s = newUser();
        as(s, get("/api/auth/me")).andExpect(status().isOk());
        as(s, post("/api/auth/logout")).andExpect(status().isOk());
        as(s, get("/api/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Session expired. Please log in again."));
        assertThat(rowsOf(idOf(s.email()))).isZero();
    }

    /** [2] 모든 기기 로그아웃은 다른 기기의 쿠키도 무효로 만들고, 로그인하지 않으면 쓸 수 없다 */
    @Test
    void logoutAllEndsEveryDevice() throws Exception {
        var phone = newUser();
        var laptop = login(phone.email());
        mvc.perform(post("/api/auth/logout-all")).andExpect(status().isUnauthorized());
        as(laptop, post("/api/auth/logout-all")).andExpect(status().isOk()).andExpect(jsonPath("$.revoked").value(2))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
        as(phone, get("/api/auth/me")).andExpect(status().isUnauthorized());
        as(laptop, get("/api/auth/me")).andExpect(status().isUnauthorized());
        login(phone.email());
    }

    /** [3] 다른 사용자의 로그아웃은 내 세션에 영향이 없다 */
    @Test
    void anotherUsersLogoutLeavesMySessionAlone() throws Exception {
        var mine = newUser();
        var other = newUser();
        as(other, post("/api/auth/logout")).andExpect(status().isOk());
        as(mine, get("/api/auth/me")).andExpect(status().isOk());
    }

    /** [4] 토큰 원문은 저장하지 않고 SHA-256 해시(64자)만 저장한다 */
    @Test
    void onlyTheHashOfTheTokenIsStored() throws Exception {
        var s = newUser();
        String token = s.cookie().getValue();
        assertThat(jdbc.queryForObject("select count(*) from user_session where token_hash = ?", Integer.class, token)).isZero();
        String stored = jdbc.queryForObject("select token_hash from user_session where user_id = ?", String.class, idOf(s.email()));
        assertThat(stored).hasSize(64).matches("[0-9a-f]{64}").isNotEqualTo(token);
        assertThat(token).hasSizeGreaterThanOrEqualTo(43);
    }

    /** [5] 절대 만료가 지나면 거부하고 행도 지운다 */
    @Test
    void anAbsolutelyExpiredSessionIsRefusedAndRemoved() throws Exception {
        var s = newUser();
        long id = idOf(s.email());
        jdbc.update("update user_session set expires_at = ? where user_id = ?", System.currentTimeMillis() - 1000, id);
        as(s, get("/api/auth/me")).andExpect(status().isUnauthorized());
        assertThat(rowsOf(id)).isZero();
    }

    /** [6] 유휴 14일을 넘기면 거부하고, 그 안이면 마지막 사용 시각이 갱신된다 */
    @Test
    void anIdleSessionExpiresButARecentOneIsRefreshed() throws Exception {
        var s = newUser();
        long id = idOf(s.email());
        long thirteenDaysAgo = System.currentTimeMillis() - Duration.ofDays(13).toMillis();
        jdbc.update("update user_session set last_seen_at = ? where user_id = ?", thirteenDaysAgo, id);
        as(s, get("/api/auth/me")).andExpect(status().isOk());
        long seen = jdbc.queryForObject("select last_seen_at from user_session where user_id = ?", Long.class, id);
        assertThat(seen).isGreaterThan(thirteenDaysAgo + Duration.ofDays(1).toMillis());

        jdbc.update("update user_session set last_seen_at = ? where user_id = ?", System.currentTimeMillis() - Duration.ofDays(15).toMillis(), id);
        as(s, get("/api/auth/me")).andExpect(status().isUnauthorized());
        assertThat(rowsOf(id)).isZero();
    }

    /** [7] 사용자당 상한(10)을 넘으면 가장 오래된 세션부터 사라지고 새 세션은 유지된다 */
    @Test
    void theOldestSessionsAreDroppedBeyondTheCap() throws Exception {
        var s = newUser();
        long id = idOf(s.email());
        String first = s.cookie().getValue();
        String last = null;
        for (int i = 0; i < 11; i++) {
            Thread.sleep(2);   // 생성 시각 순서를 구분
            last = sessions.issue(id, "test-agent-" + i).token();
        }
        assertThat(rowsOf(id)).isEqualTo(10);
        assertThat(sessions.authenticate(first)).isEmpty();
        assertThat(sessions.authenticate(last)).isPresent();
    }

    /** [8] 권한(role)은 요청마다 users 에서 읽어서, 승격과 강등이 발급된 세션에 즉시 반영된다 */
    @Test
    void roleChangesApplyToExistingSessions() throws Exception {
        var s = newUser();
        long id = idOf(s.email());
        String token = s.cookie().getValue();
        assertThat(sessions.authenticate(token).orElseThrow().role()).isEqualTo("player");
        jdbc.update("update users set role = 'admin' where id = ?", id);
        assertThat(sessions.authenticate(token).orElseThrow().role()).isEqualTo("admin");
        jdbc.update("update users set role = 'player' where id = ?", id);
        assertThat(sessions.authenticate(token).orElseThrow().role()).isEqualTo("player");
    }

    /** [9] 비활성 계정은 정지 목록 메모리와 상관없이 DB 값만으로도 거부된다 */
    @Test
    void aDisabledAccountIsRefusedFromTheDatabaseValueAlone() throws Exception {
        var s = newUser();
        jdbc.update("update users set disabled = true where id = ?", idOf(s.email()));
        assertThat(sessions.authenticate(s.cookie().getValue())).isEmpty();
    }

    /** [10] 만료 정리 작업은 만료된 행만 지운다 */
    @Test
    void purgeRemovesOnlyExpiredRows() throws Exception {
        var s = newUser();
        long id = idOf(s.email());
        sessions.issue(id, "second");
        jdbc.update("update user_session set expires_at = ? where user_id = ? limit 1", System.currentTimeMillis() - 1000, id);
        sessions.purgeExpired();
        assertThat(rowsOf(id)).isEqualTo(1);
    }

    /** [11] 쿠키 없음, 빈 값, 엉뚱한 값은 인증되지 않고 오류 없이 처리된다 */
    @Test
    void missingOrBogusTokensAreNotAuthenticated() {
        assertThat(sessions.authenticate(null)).isEmpty();
        assertThat(sessions.authenticate("")).isEmpty();
        assertThat(sessions.authenticate("not-a-real-token")).isEmpty();
        sessions.revoke(null);
        sessions.revoke("not-a-real-token");
    }
}
