package dev.abandoned.aigame.ui;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.support.ApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 영어와 일본어를 열면 언어 목록에 나오고, 요청한 언어의 화면 문구가 내려가며, 닫힌 언어는 기본 언어로 정리된다. */
@TestPropertySource(properties = "app.languages.enabled=ko,en,ja")
class LanguageEnabledSampleApiTest extends ApiTestBase {

    /** [1] 열린 언어 목록: 기본 언어가 먼저 */
    @Test
    void theOpenedLanguagesAreListedWithTheDefaultFirst() throws Exception {
        mvc.perform(get("/api/ui/languages")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("ko")).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[1].code").value("en")).andExpect(jsonPath("$[2].code").value("ja"));
    }

    /** [2] 요청한 언어의 번들이 내려가고, 헤더와 파라미터와 알 수 없는 언어를 정리한다 */
    @Test
    void eachLanguageGetsItsOwnBundle() throws Exception {
        mvc.perform(get("/api/ui/strings").param("lang", "en")).andExpect(status().isOk()).andExpect(jsonPath("$.lang").value("en"))
                .andExpect(jsonPath("$.strings['common.cancel']").value("CANCEL"));
        mvc.perform(get("/api/ui/strings").param("lang", "ja")).andExpect(jsonPath("$.lang").value("ja"));
        mvc.perform(get("/api/ui/strings").header("Accept-Language", "ja-JP,ja;q=0.9")).andExpect(jsonPath("$.lang").value("ja"));
        mvc.perform(get("/api/ui/strings").param("lang", "xx")).andExpect(jsonPath("$.lang").value("ko"));
    }
}
