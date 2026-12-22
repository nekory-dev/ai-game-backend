package dev.abandoned.aigame.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.support.ApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 화면 글자 API: 로그인 없이 받을 수 있고 ETag 로 변경 감지, 조건부 문구는 해금 전에는 내려가지 않는다. */
class UiTextApiTest extends ApiTestBase {

    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    /** [1] 로그인 없이 200, 번들 구조와 캐시 헤더, 관리자와 조건부 문구 없음 */
    @Test
    void thePublicBundleNeedsNoLogin() throws Exception {
        var res = mvc.perform(get("/api/ui/strings")).andExpect(status().isOk()).andExpect(header().exists("ETag"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")))
                .andExpect(jsonPath("$.lang").value("ko")).andExpect(jsonPath("$.version").isString())
                .andExpect(jsonPath("$.strings['auth.submit.login']").value("JACK_IN")).andReturn();
        String body = res.getResponse().getContentAsString();
        assertThat(body).doesNotContain("title.rowan.").doesNotContain("title.noa.").doesNotContain("VANTOR CORPORATION");
    }

    /** [2] 같은 ETag 로 다시 요청하면 304, 언어 헤더와 파라미터와 알 수 없는 언어는 기본 언어로 정리 */
    @Test
    void etagAndLanguageHandling() throws Exception {
        String etag = mvc.perform(get("/api/ui/strings")).andReturn().getResponse().getHeader("ETag");
        mvc.perform(get("/api/ui/strings").header("If-None-Match", etag)).andExpect(status().isNotModified());
        mvc.perform(get("/api/ui/strings").header("If-None-Match", "\"ko-stale\"")).andExpect(status().isOk());
        mvc.perform(get("/api/ui/strings").param("lang", "xx")).andExpect(jsonPath("$.lang").value("ko"));
        mvc.perform(get("/api/ui/strings").header("Accept-Language", "ko-KR,ko;q=0.9")).andExpect(jsonPath("$.lang").value("ko"));
    }

    /** [3] 타이틀 진행 응답의 texts: 해금 전에는 타이틀 문구가 없고(선택 화면 경고 문구만 존재), 해금하면 그 모드의 문구만 포함 */
    @Test
    void gatedTitleTextsFollowTheUnlocks() throws Exception {
        var u = newUser();
        long id = users.findByEmail(u.email()).orElseThrow().getId();
        as(u, get("/api/game/progress")).andExpect(status().isOk()).andExpect(jsonPath("$.texts['title.rowan.footer']").doesNotExist()).andExpect(jsonPath("$.texts['title.noa.footer']").doesNotExist()).andExpect(jsonPath("$.texts['setup.noaWarning']").exists());

        jdbc.update("insert into user_unlock (user_id, unlock_key, created_at) values (?, 'EASTER_EGG_ROWAN', 0)", id);
        var rowan = as(u, get("/api/game/progress")).andExpect(jsonPath("$.texts['title.rowan.footer']").exists()).andReturn().getResponse().getContentAsString();
        assertThat(rowan).doesNotContain("title.noa.").doesNotContain("mascot.noa.").contains("mascot.rowan.msg.1");

        jdbc.update("insert into user_unlock (user_id, unlock_key, created_at) values (?, 'EASTER_EGG_NOA', 0)", id);
        as(u, get("/api/game/progress")).andExpect(jsonPath("$.texts['title.noa.footer']").exists()).andExpect(jsonPath("$.texts['title.rowan.footer']").exists()).andExpect(jsonPath("$.texts['mascot.noa.complaint.1']").exists());
        as(newUser(), get("/api/game/progress")).andExpect(jsonPath("$.texts['title.noa.footer']").doesNotExist());
        jdbc.update("delete from user_unlock where user_id = ?", id);
    }

    /** [언어 목록] 로그인 없이 받을 수 있고, 기본 언어가 먼저이며 각 언어 자신의 이름을 가진다 */
    @Test
    void theLanguageListNeedsNoLoginAndShowsEachLanguageInItsOwnName() throws Exception {
        mvc.perform(get("/api/ui/languages")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("ko")).andExpect(jsonPath("$[0].name").value("한국어"));
    }

    /** [영어 닫힘] 기본 설정에서는 영어 문구 파일이 있어도 목록에 나오지 않고, 영어를 요청해도 기본 언어로 정리된다 */
    @Test
    void englishStaysHiddenUntilItIsEnabled() throws Exception {
        mvc.perform(get("/api/ui/languages")).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/ui/strings").param("lang", "en")).andExpect(jsonPath("$.lang").value("ko"));
    }

    /** [서버 전용 문구] 이야기 진행용 조건부 문구(story.*)는 공개 문구 번들에 없다 (스포일러 문구가 클라이언트로 내려가지 않음) */
    @Test
    void serverOnlyStoryTextsAreNotInThePublicBundle() throws Exception {
        for (String lang : new String[] {"ko", "en"}) {
            String body = mvc.perform(get("/api/ui/strings").param("lang", lang)).andReturn().getResponse().getContentAsString();
            assertThat(body).as("lang " + lang).doesNotContain("story.victor").doesNotContain("story.rowan").doesNotContain("story.noa").doesNotContain("story.echo").doesNotContain("ROWAN_POSSESSION");
        }
    }


    /** [영어 닫힘 오류] 기본 설정에서는 X-Lang 이 en 이어도 오류 메시지가 한국어다 */
    @Test
    void errorMessagesStayKoreanWhileEnglishIsClosed() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login").contentType("application/json")
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"wrong-password-1\"}").header("X-Lang", "en"))
                .andExpect(jsonPath("$.error").value("이메일 또는 비밀번호가 올바르지 않습니다."));
    }
}
