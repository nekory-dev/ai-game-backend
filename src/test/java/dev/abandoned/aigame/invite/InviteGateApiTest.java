package dev.abandoned.aigame.invite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.invite.entity.SignupRequest;
import dev.abandoned.aigame.invite.repository.InviteCodeRepository;
import dev.abandoned.aigame.invite.repository.SignupRequestRepository;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.RecordingInviteMailer;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 초대 코드가 필수인 설정(app.invite.required=true)에서 로그인 뒤의 관문 검증: 코드를 입력하지 않은 일반 계정은 로그인은 되지만
 * 게임, 저장, 기억 API 가 403 이고, 코드를 입력하면 열린다. 관리자는 코드 없이 통과한다.
 */
@TestPropertySource(properties = "app.invite.required=true")
class InviteGateApiTest extends ApiTestBase {

    @Autowired InviteService invites;
    @Autowired InviteCodeRepository codes;
    @Autowired SignupRequestRepository requests;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired RecordingInviteMailer inviteMail;

    @BeforeEach
    void reset() { inviteMail.reset(); }

    private ResultActions redeem(Session s, String code) throws Exception {
        return as(s, jsonBody(post("/api/auth/redeem-invite"), Map.of("code", code)));
    }

    private ResultActions game(Session s) throws Exception { return as(s, get("/api/game/current")); }

    /** [1] 새 계정은 가입과 인증과 로그인까지 되지만 내 정보가 needsInvite 이고 게임, 저장, 기억 API 는 403 (INVITE_REQUIRED) */
    @Test
    void anAccountWithoutACodeCanLogInButNotPlay() throws Exception {
        var s = newUser();
        as(s, get("/api/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.needsInvite").value(true));
        game(s).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_REQUIRED"));
        as(s, get("/api/saves")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_REQUIRED"));
        as(s, get("/api/vectors/stats")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_REQUIRED"));
        as(s, get("/api/game/events")).andExpect(status().isForbidden());
    }

    /** [2] 로그인 응답도 needsInvite 를 알려줌 */
    @Test
    void theLoginAnswerTellsThatACodeIsNeeded() throws Exception {
        var s = newUser();
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", s.email(), "password", "password123")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.needsInvite").value(true));
    }

    /** [3] 로그인하지 않은 요청은 403 이 아니라 기존대로 401 */
    @Test
    void anonymousRequestsStillGet401() throws Exception {
        mvc.perform(get("/api/game/current")).andExpect(status().isUnauthorized());
        mvc.perform(jsonBody(post("/api/auth/redeem-invite"), Map.of("code", "AAAA-BBBB-CCCC-DDDD"))).andExpect(status().isUnauthorized());
    }

    /** [4] 틀린 코드는 403 (INVITE_INVALID) 이고 여전히 막힘, 맞는 코드를 입력하면 열림. 한 번 열린 뒤 다른 코드를 입력해도 추가로 소진하지 않음 */
    @Test
    void aValidCodeOpensTheService() throws Exception {
        var s = newUser();
        var issued = invites.issue("", null, 1, null, null);
        var spare = invites.issue("", null, 1, null, null);

        redeem(s, "AAAA-BBBB-CCCC-DDDD").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_INVALID"));
        game(s).andExpect(status().isForbidden());

        redeem(s, issued.code().toLowerCase()).andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        as(s, get("/api/auth/me")).andExpect(jsonPath("$.needsInvite").value(false));
        game(s).andExpect(status().isNotFound());                                       // 관문을 지나 "진행 중인 게임 없음"
        as(s, get("/api/saves")).andExpect(status().isOk());

        redeem(s, spare.code()).andExpect(status().isOk());
        assertThat(codes.findById(spare.id()).orElseThrow().getUsedCount()).as("a second code is not spent").isZero();
    }

    /** [5] 1회용 코드는 두 번째 계정이 쓸 수 없고, 폐기된 코드와 다른 이메일에 묶인 코드는 거절 */
    @Test
    void usedRevokedAndForeignCodesAreRefused() throws Exception {
        var first = newUser();
        var second = newUser();
        var oneUse = invites.issue("", null, 1, null, null);
        redeem(first, oneUse.code()).andExpect(status().isOk());
        redeem(second, oneUse.code()).andExpect(status().isForbidden());

        var revoked = invites.issue("", null, 1, null, null);
        invites.revoke(revoked.id());
        redeem(second, revoked.code()).andExpect(status().isForbidden());

        var forFirst = invites.issue("", first.email(), 1, null, null);
        redeem(second, forFirst.code()).andExpect(status().isForbidden());
        game(second).andExpect(status().isForbidden());

        var forSecond = invites.issue("", second.email().toUpperCase(), 1, null, null);
        redeem(second, forSecond.code()).andExpect(status().isOk());
        game(second).andExpect(status().isNotFound());
    }

    /** [6] 관리자는 코드 없이 통과하고 (DB 의 현재 역할 기준), 관리자에서 내려오면 다시 막힘 */
    @Test
    void anAdminNeedsNoCodeAndLosesItWhenDemoted() throws Exception {
        var s = newUser();
        long id = users.findByEmail(s.email()).orElseThrow().getId();
        game(s).andExpect(status().isForbidden());
        jdbc.update("update users set role = 'admin' where id = ?", id);
        game(s).andExpect(status().isNotFound());
        as(s, get("/api/auth/me")).andExpect(jsonPath("$.needsInvite").value(false));
        jdbc.update("update users set role = 'player' where id = ?", id);
        game(s).andExpect(status().isForbidden());
    }

    /** [7] 코드가 없는 로그인 계정이 요청하면 대기 목록에 들어가고(같은 이메일은 하나), 승인되면 그 이메일로 온 코드로 입력할 수 있음 */
    @Test
    void askingForACodeLeadsToAnApprovalAndARedeemableCode() throws Exception {
        var s = newUser();
        as(s, jsonBody(post("/api/auth/invite-request"), Map.of("note", "친구 소개"))).andExpect(status().isOk());
        as(s, jsonBody(post("/api/auth/invite-request"), Map.of("note", "다시 부탁드립니다"))).andExpect(status().isOk());
        var pending = requests.findByEmail(s.email()).orElseThrow();
        assertThat(pending.getStatus()).isEqualTo(SignupRequest.PENDING);
        assertThat(pending.getNote()).isEqualTo("다시 부탁드립니다");
        assertThat(requests.findAll().stream().filter(r -> r.getEmail().equals(s.email())).count()).isEqualTo(1);

        invites.approve(pending.getId(), 1L);
        var mail = inviteMail.sentTo(s.email());
        assertThat(mail).hasSize(1);
        redeem(s, mail.get(0).code()).andExpect(status().isOk());
        game(s).andExpect(status().isNotFound());
    }

    /** [8] 코드 입력은 서버를 다시 시작해도 유지되도록 DB 에 남고, 계정을 지우면 함께 사라짐 */
    @Test
    void theRedemptionIsStoredWithTheAccount() throws Exception {
        var s = newUser();
        long id = users.findByEmail(s.email()).orElseThrow().getId();
        var issued = invites.issue("", null, 1, null, null);
        redeem(s, issued.code()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from invite_use where user_id = ?", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select invite_id from invite_use where user_id = ?", Long.class, id)).isEqualTo(issued.id());
        jdbc.update("delete from users where id = ?", id);
        assertThat(jdbc.queryForObject("select count(*) from invite_use where user_id = ?", Long.class, id)).isZero();
    }
}
