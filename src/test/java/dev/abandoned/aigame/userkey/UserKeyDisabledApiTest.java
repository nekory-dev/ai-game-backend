package dev.abandoned.aigame.userkey;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/** 기능이 꺼져 있으면(기본값) 등록과 삭제는 404, 상태는 꺼짐으로 응답한다. */
@Import(FakeGeminiConfig.class)
class UserKeyDisabledApiTest extends ApiTestBase {

    /** [1] 꺼진 상태의 상태 조회, 등록, 삭제 */
    @Test
    void whenDisabledNothingIsStored() throws Exception {
        var s = newUser();
        as(s, get("/api/credits/api-key")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.registered").value(false));
        as(s, jsonBody(put("/api/credits/api-key"), Map.of("apiKey", UserKeyApiTest.KEY, "termsVersion", "any"))).andExpect(status().isNotFound());
        as(s, delete("/api/credits/api-key")).andExpect(status().isNotFound());
    }
}
