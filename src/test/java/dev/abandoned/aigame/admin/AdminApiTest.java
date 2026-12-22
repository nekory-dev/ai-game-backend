package dev.abandoned.aigame.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.budget.UsageLog;
import dev.abandoned.aigame.budget.UsageLogRepository;
import dev.abandoned.aigame.budget.Pricing;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.RecordingInviteMailer;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** 관리자 API 의 접근 제어, 세션 분리, 신청 승인, 초대 코드, 계정 비활성화, 사용량, 본문 열람과 감사 로그 검증. */
@Import(FakeGeminiConfig.class)
@TestPropertySource(properties = {"app.admin.host=admin.test", "app.admin.jwt-secret=admin-test-secret-0123456789-abcdefghijklmnopqrstuvwxyz-ABCDEF"})
class AdminApiTest extends ApiTestBase {

    private static final String HOST = "admin.test";

    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired UsageLogRepository usage;
    @Autowired RecordingInviteMailer inviteMail;
    @Autowired dev.abandoned.aigame.support.FakeGeminiGateway gemini;

    @BeforeEach
    void reset() {
        inviteMail.reset();
        gemini.reset();
    }

    private long idOf(String email) { return users.findByEmail(email).orElseThrow().getId(); }

    /** 일반 계정을 만들고 관리자로 승격 */
    private Session newAdmin() throws Exception {
        var s = newUser();
        jdbc.update("update users set role = 'admin' where id = ?", idOf(s.email()));
        return s;
    }

    private ResultActions adminLogin(String email, String password, String host) throws Exception {
        return mvc.perform(jsonBody(post("/api/admin/auth/login"), Map.of("email", email, "password", password)).header("Host", host));
    }

    private Cookie loginCookie(Session admin) throws Exception {
        MockHttpServletResponse res = adminLogin(admin.email(), "password123", HOST).andExpect(status().isOk()).andReturn().getResponse();
        return res.getCookie(AdminJwt.COOKIE);
    }

    private ResultActions asAdmin(Cookie cookie, MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.header("Host", HOST).cookie(cookie));
    }

    private JsonNode body(ResultActions r) throws Exception { return json.readTree(r.andReturn().getResponse().getContentAsString()); }

    private long auditCount(String action) {
        Long n = jdbc.queryForObject("select count(*) from admin_audit_log where action = ?", Long.class, action);
        return n == null ? 0 : n;
    }

    // ---- 접근 제어와 세션 분리 ----

    /** [1] 관리자 호스트가 아니면 로그인도 404, 맞는 호스트라도 쿠키가 없으면 401 (포트와 대소문자는 무시) */
    @Test
    void onlyTheAdminHostIsServedAndItNeedsASession() throws Exception {
        var admin = newAdmin();
        adminLogin(admin.email(), "password123", "example.com").andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/users").header("Host", "example.com")).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/users").header("Host", HOST)).andExpect(status().isUnauthorized());
        adminLogin(admin.email(), "password123", "ADMIN.test:8443").andExpect(status().isOk());
    }

    /** [2] 로그인 실패(틀린 비밀번호, 일반 사용자, 없는 계정)는 모두 같은 401 이고 쿠키가 없음. 실패도 감사 로그에 남음 */
    @Test
    void everyKindOfLoginFailureLooksTheSame() throws Exception {
        var admin = newAdmin();
        var player = newUser();
        long before = auditCount("login.fail");
        for (var attempt : List.of(List.of(admin.email(), "wrong-password"), List.of(player.email(), "password123"), List.of("nobody@example.com", "password123"))) {
            var res = adminLogin(attempt.get(0), attempt.get(1), HOST).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("이메일 또는 비밀번호가 올바르지 않습니다.")).andReturn().getResponse();
            assertThat(res.getCookie(AdminJwt.COOKIE)).isNull();
        }
        assertThat(auditCount("login.fail")).isEqualTo(before + 3);
    }

    /** [3] 로그인하면 httpOnly, SameSite=Strict, 경로 /api/admin 쿠키를 발급하고 me 가 동작, 로그아웃은 쿠키를 지움 */
    @Test
    void theAdminSessionCookieIsLockedDown() throws Exception {
        var admin = newAdmin();
        var res = adminLogin(admin.email(), "password123", HOST).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(admin.email())).andReturn().getResponse();
        String header = res.getHeader("Set-Cookie");
        assertThat(header).startsWith("cp_admin=").contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/admin");
        var cookie = res.getCookie(AdminJwt.COOKIE);
        asAdmin(cookie, get("/api/admin/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(admin.email()));
        var out = mvc.perform(post("/api/admin/auth/logout").header("Host", HOST).cookie(cookie)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(out.getHeader("Set-Cookie")).startsWith("cp_admin=;").contains("Max-Age=0");
    }

    /** [4] 일반 로그인 쿠키는 관리자 경로에서, 관리자 쿠키는 일반 API 에서 통하지 않음 */
    @Test
    void theTwoSessionsAreNotInterchangeable() throws Exception {
        var admin = newAdmin();
        Cookie adminCookie = loginCookie(admin);
        // 같은 계정의 일반 세션 (cp_token) 으로는 관리자 API 에 못 들어감
        var normal = register(uniqueEmail());
        jdbc.update("update users set role = 'admin' where id = ?", idOf(normal.email()));
        var normalAsAdmin = login(normal.email()).cookie();
        mvc.perform(get("/api/admin/users").header("Host", HOST).cookie(normalAsAdmin)).andExpect(status().isUnauthorized());
        // 관리자 쿠키는 일반 API 에서 인증이 되지 않음
        mvc.perform(get("/api/auth/me").cookie(adminCookie)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/game/current").cookie(adminCookie)).andExpect(status().isUnauthorized());
    }

    /** [5] 다른 비밀로 서명했거나 일반 사용자 토큰을 cp_admin 쿠키로 보내거나 만료된 토큰은 401 */
    @Test
    void forgedAndExpiredAdminTokensAreRefused() throws Exception {
        var admin = newAdmin();
        long id = idOf(admin.email());
        String foreign = JWT.create().withSubject(Long.toString(id)).withAudience("aigame-admin")
                .withExpiresAt(Instant.now().plusSeconds(600)).sign(Algorithm.HMAC256("another-secret-another-secret-another-secret-1234"));
        String userToken = login(admin.email()).cookie().getValue();   // 같은 계정의 일반 세션 토큰
        String expired = JWT.create().withSubject(Long.toString(id)).withAudience("aigame-admin")
                .withExpiresAt(Date.from(Instant.now().minusSeconds(60)))
                .sign(Algorithm.HMAC256("admin-test-secret-0123456789-abcdefghijklmnopqrstuvwxyz-ABCDEF"));
        for (String token : List.of(foreign, userToken, expired, "garbage")) {
            mvc.perform(get("/api/admin/users").header("Host", HOST).cookie(new Cookie(AdminJwt.COOKIE, token))).andExpect(status().isUnauthorized());
        }
    }

    /** [6] 세션이 유효해도 계정이 관리자에서 내려오거나 비활성화되면 다음 요청부터 401 */
    @Test
    void aDemotedAdminLosesAccessImmediately() throws Exception {
        var admin = newAdmin();
        var cookie = loginCookie(admin);
        asAdmin(cookie, get("/api/admin/auth/me")).andExpect(status().isOk());
        jdbc.update("update users set role = 'player' where id = ?", idOf(admin.email()));
        asAdmin(cookie, get("/api/admin/auth/me")).andExpect(status().isUnauthorized());
    }

    // ---- 가입 신청과 초대 코드 ----

    /** [7] 신청 목록에서 승인하면 코드가 메일로 가고(응답에는 코드 없음) 신청이 승인됨으로 바뀌며 감사 로그에 남음 */
    @Test
    void approvingARequestMailsTheCodeAndIsAudited() throws Exception {
        var admin = newAdmin();
        var cookie = loginCookie(admin);
        String email = uniqueEmail();
        mvc.perform(jsonBody(post("/api/auth/signup-request"), Map.of("email", email, "note", "지인"))).andExpect(status().isOk());

        JsonNode pending = body(asAdmin(cookie, get("/api/admin/signup-requests")));
        long id = 0;
        for (JsonNode r : pending) if (r.get("email").stringValue().equals(email)) id = r.get("id").asLong();
        assertThat(id).isPositive();

        var res = asAdmin(cookie, post("/api/admin/signup-requests/" + id + "/approve")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var sent = inviteMail.sentTo(email);
        assertThat(sent).hasSize(1);
        assertThat(res).doesNotContain(sent.get(0).code());
        assertThat(body(asAdmin(cookie, get("/api/admin/signup-requests?status=approved"))).toString()).contains(email);
        assertThat(body(asAdmin(cookie, get("/api/admin/signup-requests"))).toString()).doesNotContain(email);

        String detail = jdbc.queryForObject("select detail from admin_audit_log where action = 'signup.approve' order by id desc limit 1", String.class);
        assertThat(detail).isEqualTo(email);
        assertThat(jdbc.queryForObject("select admin_user_id from admin_audit_log where action = 'signup.approve' order by id desc limit 1", Long.class))
                .isEqualTo(idOf(admin.email()));
    }

    /** [8] 거절은 메일 없이 상태만 바꾸고 알 수 없는 상태 값은 400, 없는 신청은 404 */
    @Test
    void rejectingNeverMailsAndBadInputIsRefused() throws Exception {
        var cookie = loginCookie(newAdmin());
        String email = uniqueEmail();
        mvc.perform(jsonBody(post("/api/auth/signup-request"), Map.of("email", email, "note", ""))).andExpect(status().isOk());
        long id = 0;
        for (JsonNode r : body(asAdmin(cookie, get("/api/admin/signup-requests")))) if (r.get("email").stringValue().equals(email)) id = r.get("id").asLong();
        asAdmin(cookie, post("/api/admin/signup-requests/" + id + "/reject")).andExpect(status().isOk());
        assertThat(inviteMail.sentTo(email)).isEmpty();
        assertThat(body(asAdmin(cookie, get("/api/admin/signup-requests?status=rejected"))).toString()).contains(email);
        asAdmin(cookie, get("/api/admin/signup-requests?status=bogus")).andExpect(status().isBadRequest());
        asAdmin(cookie, post("/api/admin/signup-requests/999999999/approve")).andExpect(status().isNotFound());
    }

    /** [9] 코드를 발급하면 원문은 이 응답에만 있고, 목록에는 해시도 원문도 없고, 폐기하면 가입에 쓸 수 없음 */
    @Test
    void issuedCodesShowTheirSecretOnlyOnce() throws Exception {
        var cookie = loginCookie(newAdmin());
        JsonNode issued = body(asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of("note", "친구", "maxUses", 2, "ttlDays", 3))).andExpect(status().isOk()));
        String code = issued.get("code").stringValue();
        long id = issued.get("id").asLong();
        assertThat(code).matches("([A-HJKMNP-Z2-9]{4}-){3}[A-HJKMNP-Z2-9]{4}");

        String list = asAdmin(cookie, get("/api/admin/invites")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain(code).doesNotContain(code.replace("-", "")).doesNotContain("codeHash").doesNotContain("code_hash");
        JsonNode row = null;
        for (JsonNode r : json.readTree(list)) if (r.get("id").asLong() == id) row = r;
        assertThat(row.get("state").stringValue()).isEqualTo("active");
        assertThat(row.get("maxUses").asInt()).isEqualTo(2);

        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", uniqueEmail(), "password", "password123", "inviteCode", code))).andExpect(status().isCreated());
        asAdmin(cookie, delete("/api/admin/invites/" + id)).andExpect(status().isOk());
        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", uniqueEmail(), "password", "password123", "inviteCode", code))).andExpect(status().isForbidden());
        for (JsonNode r : body(asAdmin(cookie, get("/api/admin/invites")))) if (r.get("id").asLong() == id) assertThat(r.get("state").stringValue()).isEqualTo("revoked");

        String detail = jdbc.queryForObject("select detail from admin_audit_log where action = 'invite.issue' order by id desc limit 1", String.class);
        assertThat(detail).doesNotContain(code).contains("note=친구");
    }

    /** [10] 발급 입력 검증: 사용 횟수와 유효 기간 범위, 이메일 형식 */
    @Test
    void issuingValidatesItsInput() throws Exception {
        var cookie = loginCookie(newAdmin());
        asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of("maxUses", 0))).andExpect(status().isBadRequest());
        asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of("maxUses", 101))).andExpect(status().isBadRequest());
        asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of("ttlDays", 0))).andExpect(status().isBadRequest());
        asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of("email", "not-an-email"))).andExpect(status().isBadRequest());
        asAdmin(cookie, delete("/api/admin/invites/999999999")).andExpect(status().isNotFound());
        asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of())).andExpect(status().isOk());       // 기본값: 1회용, 설정된 기간
    }

    // ---- 계정, 사용량 ----

    /** [11] 계정 목록은 검색과 비용(원)을 보여주고 비밀번호 해시를 포함하지 않음 */
    @Test
    void theUserListShowsCostsWithoutSecrets() throws Exception {
        var cookie = loginCookie(newAdmin());
        var player = newUser();
        usage.save(new UsageLog(idOf(player.email()), "s", 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), 724_638, System.currentTimeMillis()));   // 약 1,000원
        String raw = asAdmin(cookie, get("/api/admin/users").param("q", player.email().substring(0, 10))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(raw).doesNotContain("password").doesNotContain("$2a$").doesNotContain("passwordHash");
        JsonNode row = null;
        for (JsonNode r : json.readTree(raw)) if (r.get("email").stringValue().equals(player.email())) row = r;
        assertThat(row).isNotNull();
        assertThat(row.get("todayKrw").asLong()).isEqualTo(1000);
        assertThat(row.get("monthKrw").asLong()).isGreaterThanOrEqualTo(1000);
        assertThat(row.get("disabled").booleanValue()).isFalse();
        assertThat(row.get("role").stringValue()).isEqualTo("player");
    }

    /** [12] 계정 비활성화: 로그인 403, 이미 발급된 세션도 즉시 401(세션 삭제), 복구하면 새로 로그인해 다시 가능. 관리자는 비활성화 불가 */
    @Test
    void disablingAnAccountCutsOffItsSessionsAtOnce() throws Exception {
        var cookie = loginCookie(newAdmin());
        var player = newUser();
        long id = idOf(player.email());
        mvc.perform(get("/api/auth/me").cookie(player.cookie())).andExpect(status().isOk());

        asAdmin(cookie, post("/api/admin/users/" + id + "/disable")).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(player.cookie())).andExpect(status().isUnauthorized());
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", player.email(), "password", "password123"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", player.email(), "password", "wrong-password"))).andExpect(status().isUnauthorized());

        asAdmin(cookie, post("/api/admin/users/" + id + "/enable")).andExpect(status().isOk());
        // 정지 때 세션이 삭제되므로 복구해도 옛 쿠키는 되살아나지 않고, 새로 로그인해야 한다
        mvc.perform(get("/api/auth/me").cookie(player.cookie())).andExpect(status().isUnauthorized());
        var again = login(player.email());
        mvc.perform(get("/api/auth/me").cookie(again.cookie())).andExpect(status().isOk());

        var other = newAdmin();
        asAdmin(cookie, post("/api/admin/users/" + idOf(other.email()) + "/disable")).andExpect(status().isConflict());
        asAdmin(cookie, post("/api/admin/users/999999999/disable")).andExpect(status().isNotFound());
        assertThat(auditCount("user.disable")).isPositive();
        assertThat(auditCount("user.enable")).isPositive();
    }

    /** [13] 사용량 요약: 일반 사용자와 관리자를 나누고 월 합계에서 관리자는 제외, 한도 값을 함께 표시 */
    @Test
    void theUsageSummarySeparatesAdminSpending() throws Exception {
        var admin = newAdmin();
        var cookie = loginCookie(admin);
        var player = newUser();
        long now = System.currentTimeMillis();
        long before = body(asAdmin(cookie, get("/api/admin/usage/summary"))).get("monthKrw").asLong();
        usage.save(new UsageLog(idOf(player.email()), "s", 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), 1_449_276, now));      // 약 2,000원
        usage.save(new UsageLog(idOf(admin.email()), "s", 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), 3_623_188, now));       // 약 5,000원
        JsonNode summary = body(asAdmin(cookie, get("/api/admin/usage/summary")).andExpect(status().isOk()));
        assertThat(summary.get("monthKrw").asLong()).isEqualTo(before + 2000);            // 관리자 5,000원은 합계에 없음
        assertThat(summary.get("monthLimitKrw").asLong()).isEqualTo(50_000);
        assertThat(summary.get("dailyLimitKrw").asLong()).isEqualTo(300);
        JsonNode today = summary.get("days").get(0);
        assertThat(today.get("playersKrw").asLong()).isGreaterThanOrEqualTo(2000);
        assertThat(today.get("adminKrw").asLong()).isGreaterThanOrEqualTo(5000);
        assertThat(today.get("calls").asLong()).isGreaterThanOrEqualTo(2);
    }

    // ---- 본문 열람 ----

    /** [14] 대화 원문은 사유가 있어야 보이고, 감사 로그를 남기되 로그에 본문은 없음. 다른 계정의 게임은 404 */
    @Test
    void readingAStoryNeedsAReasonAndLeavesATrail() throws Exception {
        var cookie = loginCookie(newAdmin());
        var player = newUser();
        long playerId = idOf(player.email());
        var created = as(player, jsonBody(post("/api/game/sessions"), Map.of("profile", Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
                "cyberware", "샘플 임플란트", "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.", "initialTier", 45)))).andExpect(status().isCreated()).andReturn();
        String sid = json.readTree(created.getResponse().getContentAsString()).get("sessionId").stringValue();

        JsonNode sessions = body(asAdmin(cookie, get("/api/admin/users/" + playerId + "/sessions")).andExpect(status().isOk()));
        assertThat(sessions.toString()).contains(sid).doesNotContain("content");

        long readsBefore = auditCount("story.read");
        asAdmin(cookie, get("/api/admin/users/" + playerId + "/sessions/" + sid + "/messages")).andExpect(status().isBadRequest());
        asAdmin(cookie, get("/api/admin/users/" + playerId + "/sessions/" + sid + "/messages").param("reason", "ab")).andExpect(status().isBadRequest());
        assertThat(auditCount("story.read")).as("a refused read leaves no entry").isEqualTo(readsBefore);

        JsonNode messages = body(asAdmin(cookie, get("/api/admin/users/" + playerId + "/sessions/" + sid + "/messages").param("reason", "신고 접수 확인"))
                .andExpect(status().isOk()));
        assertThat(messages).isNotEmpty();
        assertThat(messages.get(0).get("role").stringValue()).isEqualTo("model");
        assertThat(messages.get(0).get("content").stringValue()).isNotBlank();
        assertThat(auditCount("story.read")).isEqualTo(readsBefore + 1);
        String detail = jdbc.queryForObject("select detail from admin_audit_log where action = 'story.read' order by id desc limit 1", String.class);
        assertThat(detail).contains("신고 접수 확인").contains("user=" + playerId).doesNotContain(messages.get(0).get("content").stringValue());

        var stranger = newUser();
        asAdmin(cookie, get("/api/admin/users/" + idOf(stranger.email()) + "/sessions/" + sid + "/messages").param("reason", "다른 계정 시도"))
                .andExpect(status().isNotFound());
    }

    /** [15] 감사 로그 조회는 최신순이고 개수를 제한 */
    @Test
    void theAuditTrailListsTheNewestFirst() throws Exception {
        var cookie = loginCookie(newAdmin());
        asAdmin(cookie, jsonBody(post("/api/admin/invites"), Map.of("note", "감사 확인"))).andExpect(status().isOk());
        JsonNode trail = body(asAdmin(cookie, get("/api/admin/audit").param("limit", "3")).andExpect(status().isOk()));
        assertThat(trail).hasSizeLessThanOrEqualTo(3);
        assertThat(trail.get(0).get("action").stringValue()).isEqualTo("invite.issue");
        assertThat(trail.get(0).get("detail").stringValue()).contains("감사 확인");
    }

    private Session login(String email) throws Exception {
        var res = mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "password123"))).andExpect(status().isOk()).andReturn().getResponse();
        return new Session(res.getCookie("cp_token"), email);
    }
}
