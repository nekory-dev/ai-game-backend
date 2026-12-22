package dev.abandoned.aigame;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.support.ApiTestBase;
import org.junit.jupiter.api.Test;

/** 헬스 응답의 서버 시작 시각: 화면이 새 배포를 감지하는 데 쓰므로 같은 서버에서는 변하지 않고 캐시되지 않아야 한다. */
class HealthVersionTest extends ApiTestBase {

    private long startedAt() throws Exception {
        var res = mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("startedAt").asLong();
    }

    /** [1] 시작 시각은 과거의 유효한 시각이고, 같은 서버에서 여러 번 조회해도 같다 */
    @Test
    void startedAtIsStableWithinOneServerAndInThePast() throws Exception {
        long first = startedAt();
        assertThat(first).isGreaterThan(1_700_000_000_000L).isLessThanOrEqualTo(System.currentTimeMillis());
        Thread.sleep(5);
        assertThat(startedAt()).isEqualTo(first);
    }

    /** [2] 인증 없이 조회되고 비밀 정보는 담지 않는다 (필드는 status 와 startedAt 뿐) */
    @Test
    void publicAndOnlyCarriesStatusAndStartTime() throws Exception {
        var res = mvc.perform(get("/api/health")).andExpect(status().isOk()).andReturn();
        var body = json.readTree(res.getResponse().getContentAsString());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("status", "startedAt");
    }
}
