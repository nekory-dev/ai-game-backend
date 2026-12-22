package dev.abandoned.aigame.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.profile.service.BirthEasterEgg;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 프로필 API: 기본값, 닉네임 규칙과 식별 번호, 생년월일 규칙과 이스터에그, 생년월일 비노출, AI 호출에 들어가지 않음. */
@Import(FakeGeminiConfig.class)
class ProfileApiTest extends ApiTestBase {

    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeGeminiGateway gemini;

    @BeforeEach
    void reset() { gemini.reset(); }

    private long idOf(Session s) { return users.findByEmail(s.email()).orElseThrow().getId(); }

    private ResultActions save(Session s, Object nickname, Object birthDate) throws Exception {
        var body = new java.util.HashMap<String, Object>();
        body.put("nickname", nickname);
        body.put("birthDate", birthDate);
        return as(s, jsonBody(put("/api/auth/profile"), body));
    }

    private JsonNode read(ResultActions r) throws Exception { return json.readTree(r.andReturn().getResponse().getContentAsString()); }

    /** [1] 가입하면 기본 닉네임 NOMAD 와 4자리 번호가 생기고 생년월일은 비어 있다. /me 에도 닉네임과 번호가 있다 */
    @Test
    void newAccountsGetADefaultProfile() throws Exception {
        var u = newUser();
        as(u, get("/api/auth/profile")).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.nickname").value("NOMAD")).andExpect(jsonPath("$.tag").value(org.hamcrest.Matchers.matchesPattern("\\d{4}")))
                .andExpect(jsonPath("$.birthDate").doesNotExist());
        as(u, get("/api/auth/me")).andExpect(jsonPath("$.user.nickname").value("NOMAD")).andExpect(jsonPath("$.user.tag").exists());
        mvc.perform(get("/api/auth/profile")).andExpect(status().isUnauthorized());
    }

    /** [2] 닉네임을 바꿔도 식별 번호는 유지되고, 닉네임은 중복되어도 된다 */
    @Test
    void nicknamesCanRepeatAndTheTagStays() throws Exception {
        var a = newUser();
        var b = newUser();
        String tagBefore = read(as(a, get("/api/auth/profile"))).get("tag").stringValue();

        save(a, "Alex", null).andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("Alex")).andExpect(jsonPath("$.tag").value(tagBefore));
        save(b, "Alex", null).andExpect(status().isOk());
        Long same = jdbc.queryForObject("select count(*) from user_profile where nickname = 'Alex' and user_id in (?, ?)", Long.class, idOf(a), idOf(b));
        assertThat(same).isEqualTo(2);
    }

    /** [3] 같은 (닉네임, 번호) 가 되면 번호를 새로 뽑아 유일성을 지킨다 */
    @Test
    void aClashingTagIsReassigned() throws Exception {
        var a = newUser();
        var b = newUser();
        save(a, "Kiroshi", null).andExpect(status().isOk());
        String aTag = read(as(a, get("/api/auth/profile"))).get("tag").stringValue();
        jdbc.update("update user_profile set tag = ? where user_id = ?", aTag, idOf(b));   // b 의 번호를 a 와 같게 만든다 (닉네임이 달라 제약에 안 걸림)

        JsonNode saved = read(save(b, "Kiroshi", null).andExpect(status().isOk()));
        assertThat(saved.get("tag").stringValue()).isNotEqualTo(aTag);
        Long pairs = jdbc.queryForObject("select count(*) from (select 1 from user_profile where nickname = 'Kiroshi' group by nickname, tag) t", Long.class);
        assertThat(pairs).isEqualTo(2);
    }

    /** [4] 닉네임 규칙: 2~16자, 한글과 영문과 숫자와 공백과 _ - 만, 앞뒤와 연속 공백 불가 */
    @Test
    void nicknameRulesAreEnforcedByTheServer() throws Exception {
        var u = newUser();
        for (String bad : new String[] {"a", "x".repeat(17), "<script>", "닉네임!", "  ", "두  칸", "😀😀", "a@b.com"}) {
            save(u, bad, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NICKNAME_INVALID"));
        }
        for (String good : new String[] {"ab", "Alex", "Harbor City-2", "R1_A", "일이삼사오육칠팔구십일이삼사오육"}) {
            save(u, good, null).andExpect(status().isOk());
        }
        save(u, "  앞뒤공백  ", null).andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("앞뒤공백"));
        save(u, null, null).andExpect(status().isBadRequest());
    }

    /** [5] 생년월일: 1900년 이전도 저장, 지울 수 있고, 미래와 1000년 이전은 거절. /me 에는 생년월일이 없다 */
    @Test
    void birthDatesAreStoredButNeverShownInMe() throws Exception {
        var u = newUser();
        save(u, "Alex", "1850-03-04").andExpect(status().isOk()).andExpect(jsonPath("$.birthDate").value("1850-03-04"));
        as(u, get("/api/auth/profile")).andExpect(jsonPath("$.birthDate").value("1850-03-04"));
        String me = as(u, get("/api/auth/me")).andReturn().getResponse().getContentAsString();
        // 임의 이메일에 연도 숫자가 우연히 섞일 수 있으므로 생년월일 전체 문자열로 검사
        assertThat(me).doesNotContain("1850-03-04").doesNotContain("birth");

        save(u, "Alex", "2099-01-01").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BIRTH_INVALID"));
        save(u, "Alex", "0999-12-31").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BIRTH_INVALID"));
        save(u, "Alex", "not-a-date").andExpect(status().isBadRequest());
        as(u, get("/api/auth/profile")).andExpect(jsonPath("$.birthDate").value("1850-03-04"));   // 거절된 요청은 값을 바꾸지 않는다

        save(u, "Alex", null).andExpect(status().isOk()).andExpect(jsonPath("$.birthDate").doesNotExist());
    }

    /** [6] 입력 시각은 값이 바뀔 때만 갱신된다 */
    @Test
    void birthDateTimestampOnlyMovesWhenTheValueChanges() throws Exception {
        var u = newUser();
        long id = idOf(u);
        save(u, "Alex", "1999-05-05").andExpect(status().isOk());
        jdbc.update("update user_profile set birth_date_updated_at = 111 where user_id = ?", id);
        save(u, "새이름", "1999-05-05").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select birth_date_updated_at from user_profile where user_id = ?", Long.class, id)).isEqualTo(111);
        save(u, "새이름", "1999-05-06").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select birth_date_updated_at from user_profile where user_id = ?", Long.class, id)).isGreaterThan(111);
    }

    /** [7] 2111, 2112년은 이스터에그: 서버가 가진 대사 10개 중 하나로 400 BIRTH_EASTER_EGG, 저장하지 않는다, 매번 달라질 수 있다 */
    @Test
    void theEasterEggYearsAreRefusedWithAServerSideLine() throws Exception {
        assertThat(BirthEasterEgg.LINES_A).hasSize(10).doesNotHaveDuplicates();
        assertThat(BirthEasterEgg.LINES_B).hasSize(10).doesNotHaveDuplicates();
        var u = newUser();
        Set<String> seenA = new HashSet<>(), seenB = new HashSet<>();
        for (int i = 0; i < 40; i++) {
            seenA.add(read(save(u, "Alex", "2111-06-15").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BIRTH_EASTER_EGG"))).get("error").stringValue());
            seenB.add(read(save(u, "Alex", "2112-01-01").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BIRTH_EASTER_EGG"))).get("error").stringValue());
        }
        String prefix = "[" + BirthEasterEgg.SPEAKER + "] ";
        assertThat(seenA).allMatch(l -> l.startsWith(prefix) && BirthEasterEgg.LINES_A.contains(l.substring(prefix.length())));
        assertThat(seenB).allMatch(l -> l.startsWith(prefix) && BirthEasterEgg.LINES_B.contains(l.substring(prefix.length())));
        assertThat(seenA.size()).isGreaterThan(1);
        assertThat(seenB.size()).isGreaterThan(1);
        as(u, get("/api/auth/profile")).andExpect(jsonPath("$.birthDate").doesNotExist());
    }

    /** [8] 닉네임과 생년월일은 AI 호출에 들어가지 않는다 */
    @Test
    void profileDataNeverReachesTheModel() throws Exception {
        var u = newUser();
        save(u, "ZXQVMARKER", "1987-02-03").andExpect(status().isOk());
        var res = as(u, jsonBody(post("/api/game/sessions"), Map.of("profile", Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
                "cyberware", "샘플 임플란트", "background", "반토르 생체 실험 생존자.", "initialTier", 45)))).andExpect(status().isCreated()).andReturn();
        String id = json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
        gemini.answer("문이 열렸다.");
        gemini.answer("{\"thinking\":\"t\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
                + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"기록\"],\"npcMemory\":[]}");
        as(u, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "문을 연다"))).andExpect(status().isOk());

        assertThat(gemini.calls()).isNotEmpty();
        for (var call : gemini.calls()) {
            String all = call.contents() + " " + call.config();
            assertThat(all).doesNotContain("ZXQVMARKER").doesNotContain("1987-02-03");
        }
        jdbc.update("delete from usage_log where user_id = ?", idOf(u));
    }

    /** [언어] 계정 언어는 처음에 비어 있고, 지원 언어만 저장되며(대소문자와 공백 정리), 지원하지 않는 언어는 400, 로그인이 필요 */
    @Test
    void theAccountLanguageIsEmptyAtFirstAndOnlySupportedOnesAreSaved() throws Exception {
        var u = newUser();
        assertThat(read(as(u, get("/api/auth/profile")).andExpect(status().isOk())).get("language").isNull()).isTrue();

        as(u, jsonBody(put("/api/auth/profile/language"), Map.of("language", " KO "))).andExpect(status().isOk()).andExpect(jsonPath("$.language").value("ko"));
        as(u, get("/api/auth/profile")).andExpect(jsonPath("$.language").value("ko"));

        as(u, jsonBody(put("/api/auth/profile/language"), Map.of("language", "xx"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LANGUAGE_UNSUPPORTED"));
        as(u, get("/api/auth/profile")).andExpect(jsonPath("$.language").value("ko"));            // 거절된 값은 저장되지 않음

        mvc.perform(jsonBody(put("/api/auth/profile/language"), Map.of("language", "ko"))).andExpect(status().isUnauthorized());
    }
}
