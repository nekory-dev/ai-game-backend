package dev.abandoned.aigame.invite;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.support.ApiTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 초대 코드가 필수가 아닌 기본 설정에서도 코드를 적어 보내면 검증하는지 확인 (코드 없는 가입은 기존대로 동작). */
class InviteOptionalRegisterApiTest extends ApiTestBase {

    /** [1] 코드 없는 가입은 기존대로 201 */
    @Test
    void registeringWithoutACodeStillWorks() throws Exception {
        signUp(uniqueEmail());
    }

    /** [1-1] 필수가 아닌 기본 설정에서는 코드 없이 로그인한 계정도 게임 API 를 바로 쓰고 내 정보에 needsInvite 가 false */
    @Test
    void withoutTheRequirementNobodyIsGated() throws Exception {
        var s = newUser();
        as(s, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.needsInvite").value(false));
        as(s, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/game/current")).andExpect(status().isNotFound());
    }

    /** [2] 틀린 코드를 적어 보내면 필수가 아니어도 403 */
    @Test
    void aWrongCodeIsRefusedEvenWhenNotRequired() throws Exception {
        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", uniqueEmail(), "password", "password123", "inviteCode", "AAAA-BBBB-CCCC-DDDD")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITE_INVALID"));
    }
}
