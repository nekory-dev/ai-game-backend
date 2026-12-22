package dev.abandoned.aigame.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.support.ApiTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 관리자 호스트와 비밀을 설정하지 않은 기본 상태에서는 /api/admin/** 가 존재하지 않는 경로처럼 보이는지 검증 (배포해도 노출되지 않음). */
class AdminDisabledApiTest extends ApiTestBase {

    /** [1] 어떤 호스트로 와도 모든 관리자 경로가 404 */
    @Test
    void theAdminApiIsInvisibleUntilItIsConfigured() throws Exception {
        mvc.perform(get("/api/admin/auth/me").header("Host", "admin.test")).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/users").header("Host", "localhost")).andExpect(status().isNotFound());
        mvc.perform(jsonBody(post("/api/admin/auth/login"), Map.of("email", "a@example.com", "password", "password123")).header("Host", "admin.test"))
                .andExpect(status().isNotFound());
    }
}
