package dev.abandoned.aigame;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.abandoned.aigame.support.ApiTestBase;

/** 이메일 인증 흐름 검증: 인증 메일 링크, 일회용 토큰(해시만 저장), 만료, 재발송 쿨다운, 계정 존재 여부 비노출. */
class EmailVerificationTest extends ApiTestBase {

    @Autowired JdbcTemplate jdbc;

    /**
     * [1] 로그인 요청 후 응답 상태 코드 검증
     *
     * @param expectedStatus 기대 HTTP 상태 코드
     */
    private void login(String email, int expectedStatus) throws Exception {
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "password123")))
                .andExpect(status().is(expectedStatus));
    }

    /** [2] 가입 시 인증 링크 메일 발송, 링크 열기 전 로그인 403(EMAIL_NOT_VERIFIED), 인증 후 로그인 성공 */
    @Test
    void signUpMailsALinkAndLoginIsBlockedUntilItIsOpened() throws Exception {
        String email = uniqueEmail();
        signUp(email);

        var mail = mailbox.last(email);
        assertThat(mail.link()).startsWith("http://localhost:3000/api/auth/verify-email?token=");

        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "password123")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        // 비밀번호가 틀리면 미인증 계정임을 드러내지 않음 (code 없음)
        mvc.perform(jsonBody(post("/api/auth/login"), Map.of("email", email, "password", "wrongpass1")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").doesNotExist());

        mvc.perform(get("/api/auth/verify-email").param("token", mail.token()))
                .andExpect(status().isFound()).andExpect(header().string("Location", "http://localhost:3000/?verified=1"));
        login(email, 200);
    }

    /** [3] 토큰은 1회만 유효, DB 에는 원문 대신 해시만 저장 */
    @Test
    void aTokenWorksOnceAndOnlyTheHashIsStored() throws Exception {
        String email = uniqueEmail();
        signUp(email);
        String token = mailbox.last(email).token();

        Integer rawStored = jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE token_hash = ?", Integer.class, token);
        assertThat(rawStored).isZero();

        mvc.perform(get("/api/auth/verify-email").param("token", token))
                .andExpect(header().string("Location", "http://localhost:3000/?verified=1"));
        mvc.perform(get("/api/auth/verify-email").param("token", token))
                .andExpect(status().isFound()).andExpect(header().string("Location", "http://localhost:3000/?verified=0"));
    }

    /** [4] 알 수 없는 토큰, 토큰 누락, 만료 토큰은 verified=0 리다이렉트, 로그인 403 유지 */
    @Test
    void unknownMissingAndExpiredTokensAreRejected() throws Exception {
        mvc.perform(get("/api/auth/verify-email").param("token", "nope"))
                .andExpect(header().string("Location", "http://localhost:3000/?verified=0"));
        mvc.perform(get("/api/auth/verify-email"))
                .andExpect(header().string("Location", "http://localhost:3000/?verified=0"));

        String email = uniqueEmail();
        signUp(email);
        jdbc.update("UPDATE email_verifications SET expires_at = 1");
        mvc.perform(get("/api/auth/verify-email").param("token", mailbox.last(email).token()))
                .andExpect(header().string("Location", "http://localhost:3000/?verified=0"));
        login(email, 403);
    }

    /** [5] 재발송은 쿨다운 이후에만 새 링크 발급, 이전 토큰은 무효화 */
    @Test
    void resendIssuesAFreshLinkAndInvalidatesTheOldOneAfterTheCooldown() throws Exception {
        String email = uniqueEmail();
        signUp(email);
        String first = mailbox.last(email).token();

        // 쿨다운 안에서는 메일을 보내지 않고 응답은 동일
        mvc.perform(jsonBody(post("/api/auth/resend-verification"), Map.of("email", email)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        assertThat(mailbox.sentTo(email)).hasSize(1);

        jdbc.update("UPDATE email_verifications SET created_at = created_at - 120000");
        mvc.perform(jsonBody(post("/api/auth/resend-verification"), Map.of("email", email.toUpperCase())))
                .andExpect(status().isOk());
        assertThat(mailbox.sentTo(email)).hasSize(2);
        String second = mailbox.last(email).token();
        assertThat(second).isNotEqualTo(first);

        mvc.perform(get("/api/auth/verify-email").param("token", first))
                .andExpect(header().string("Location", "http://localhost:3000/?verified=0"));
        mvc.perform(get("/api/auth/verify-email").param("token", second))
                .andExpect(header().string("Location", "http://localhost:3000/?verified=1"));
    }

    /** [6] 재발송 응답은 없는 이메일과 인증 완료 이메일에서도 동일(200, 메일 미발송), 형식 오류만 400 */
    @Test
    void resendRevealsNothingAboutUnknownOrVerifiedEmails() throws Exception {
        mvc.perform(jsonBody(post("/api/auth/resend-verification"), Map.of("email", "ghost@example.com")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        assertThat(mailbox.sentTo("ghost@example.com")).isEmpty();

        var s = newUser();
        mvc.perform(jsonBody(post("/api/auth/resend-verification"), Map.of("email", s.email())))
                .andExpect(status().isOk());
        assertThat(mailbox.sentTo(s.email())).hasSize(1); // 가입 메일 1통뿐

        mvc.perform(jsonBody(post("/api/auth/resend-verification"), Map.of("email", "bad")))
                .andExpect(status().isBadRequest());
    }

    /** [7] 신규 계정의 email_verified 는 false 로 저장 */
    @Test
    void aNewAccountIsStoredAsUnverified() throws Exception {
        String email = uniqueEmail();
        signUp(email);
        Boolean verified = jdbc.queryForObject("SELECT email_verified FROM users WHERE email = ?", Boolean.class, email);
        assertThat(verified).isFalse();
    }
}
