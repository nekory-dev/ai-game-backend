package dev.abandoned.aigame.legal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.support.ApiTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** 가입 때 약관 동의: 서버가 약관 본문과 버전을 주고, 현재 버전에 동의해야 계정이 만들어지며 동의가 기록된다. */
@TestPropertySource(properties = {"app.terms.required=true", "app.terms.version=test-v1"})
class TermsApiTest extends ApiTestBase {

    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    /** [1] 약관은 로그인 없이 받을 수 있고 본문과 버전은 서버가 준다 */
    @Test
    void termsComeFromTheServerWithoutLogin() throws Exception {
        mvc.perform(get("/api/legal/terms")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value("test-v1")).andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.title").value("서비스 이용약관 (예시)")).andExpect(jsonPath("$.body").value(org.hamcrest.Matchers.containsString("제1조")));
    }

    /** [2] 약관 버전이 없거나 현재 버전이 아니면 400 TERMS_REQUIRED 이고 계정이 만들어지지 않는다 */
    @Test
    void registrationNeedsTheCurrentTermsVersion() throws Exception {
        String email = uniqueEmail();
        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", email, "password", "password123"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TERMS_REQUIRED"));
        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", email, "password", "password123", "termsVersion", "old-v0"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TERMS_REQUIRED"));
        assertThat(users.findByEmail(email)).isEmpty();
    }

    /** [3] 현재 버전에 동의하면 가입되고 동의 기록과 기본 프로필이 만들어진다 */
    @Test
    void agreeingCreatesTheAccountTheRecordAndTheProfile() throws Exception {
        String email = uniqueEmail();
        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", email, "password", "password123", "termsVersion", "test-v1")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.user.nickname").value("NOMAD"));
        long id = users.findByEmail(email).orElseThrow().getId();
        assertThat(jdbc.queryForList("select terms_version from terms_agreement where user_id = ?", String.class, id)).containsExactly("test-v1");
        assertThat(jdbc.queryForObject("select count(*) from user_profile where user_id = ?", Long.class, id)).isEqualTo(1);
    }
}
