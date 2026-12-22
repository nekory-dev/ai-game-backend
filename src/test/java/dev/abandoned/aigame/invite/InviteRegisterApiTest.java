package dev.abandoned.aigame.invite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.support.ApiTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** 초대 코드가 필수인 설정(app.invite.required=true)에서도 가입 자체는 코드 없이 되고(게이트는 로그인 뒤), 코드를 적어 보내면 가입 때 검증하고 소진하는지 검증. */
@TestPropertySource(properties = "app.invite.required=true")
class InviteRegisterApiTest extends ApiTestBase {

    @Autowired InviteService invites;
    @Autowired UserRepository users;

    private ResultActions register(String email, String code) throws Exception {
        Map<String, Object> body = code == null ? Map.of("email", email, "password", "password123")
                : Map.of("email", email, "password", "password123", "inviteCode", code);
        return mvc.perform(jsonBody(post("/api/auth/register"), body));
    }

    /** 코드가 필수인 설정에서 이미 가입된 계정을 만든다 (코드를 발급해 가입). */
    private String existingAccount() throws Exception {
        String email = uniqueEmail();
        register(email, invites.issue("", null, 1, null, null).code()).andExpect(status().isCreated());
        return email;
    }

    /** [1] 코드 없이도 가입은 되고 (코드는 로그인 뒤 입력), 틀린 코드를 적어 보내면 403 이고 계정이 만들어지지 않음 */
    @Test
    void registeringNeedsNoCodeButAWrongCodeIsRefused() throws Exception {
        String free = uniqueEmail();
        register(free, null).andExpect(status().isCreated());
        assertThat(users.findByEmail(free)).isPresent();

        String wrong = uniqueEmail();
        register(wrong, "AAAA-BBBB-CCCC-DDDD").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_INVALID"));
        assertThat(users.findByEmail(wrong)).isEmpty();
    }

    /** [2] 유효한 코드로 가입하면 201 이고 같은 코드는 다시 쓸 수 없음 */
    @Test
    void aValidCodeWorksOnceForASingleUseCode() throws Exception {
        var issued = invites.issue("", null, 1, null, null);
        String first = uniqueEmail();
        register(first, issued.code()).andExpect(status().isCreated());
        assertThat(users.findByEmail(first)).isPresent();

        String second = uniqueEmail();
        register(second, issued.code()).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_INVALID"));
        assertThat(users.findByEmail(second)).isEmpty();
    }

    /** [3] 이메일에 묶인 코드는 그 이메일로만 가입 가능 (대소문자 무시), 다른 이메일은 계정이 만들어지지 않음 */
    @Test
    void aCodeBoundToAnEmailWorksOnlyForThatEmail() throws Exception {
        String owner = uniqueEmail();
        var issued = invites.issue("", owner, 1, null, null);
        String other = uniqueEmail();
        register(other, issued.code()).andExpect(status().isForbidden());
        assertThat(users.findByEmail(other)).isEmpty();
        register(owner.toUpperCase(), issued.code().toLowerCase()).andExpect(status().isCreated());
    }

    /** [4] 코드 없이 이미 가입된 이메일로 가입하면 409 */
    @Test
    void aTakenEmailWithoutACodeIsAConflict() throws Exception {
        String taken = existingAccount();
        register(taken, null).andExpect(status().isConflict());
    }

    /** [5] 이미 가입된 이메일에 유효한 코드를 써도 409 이고 코드는 소진되지 않음 */
    @Test
    void aDuplicateEmailLeavesTheCodeUnspent() throws Exception {
        String taken = existingAccount();
        var issued = invites.issue("", null, 1, null, null);
        register(taken, issued.code()).andExpect(status().isConflict());
        register(uniqueEmail(), issued.code()).andExpect(status().isCreated());     // 코드가 그대로 남아 있어 다른 이메일이 쓸 수 있음
    }
}
