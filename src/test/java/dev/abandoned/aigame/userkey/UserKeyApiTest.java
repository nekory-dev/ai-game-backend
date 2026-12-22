package dev.abandoned.aigame.userkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** 이용자 API 키 등록, 조회, 삭제 API 검증 (기능 켜짐). 검증 호출은 가짜 모델로 대체. */
@Import(FakeGeminiConfig.class)
@TestPropertySource(properties = {"app.user-key.enabled=true", "app.user-key.encryption-key=" + ApiKeyVaultTest.MASTER})
class UserKeyApiTest extends ApiTestBase {

    static final String KEY = "fakeKeyTEST-user-key_0123456789abcdefghij";
    static final String KEY2 = "fakeKeyTEST-other-key_9876543210zyxwvutsr";

    @Autowired FakeGeminiGateway gemini;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() { gemini.reset(); }

    private long idOf(Session s) { return users.findByEmail(s.email()).orElseThrow().getId(); }

    private org.springframework.test.web.servlet.ResultActions registerKey(Session s, String key) throws Exception {
        return as(s, jsonBody(put("/api/credits/api-key"), Map.of("apiKey", key, "termsVersion", "any")));
    }

    /** [1] 등록하면 끝 4자리만 응답하고 키 값은 어떤 응답에도 없으며, 구글 호출은 그 키로 서사 모델과 임베딩 모델에 나간다 */
    @Test
    void registeringStoresTheKeyAndNeverEchoesIt() throws Exception {
        var s = newUser();
        String body = registerKey(s, KEY).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(KEY).contains("\"registered\":true").contains("\"last4\":\"" + KEY.substring(KEY.length() - 4) + "\"");
        assertThat(gemini.embedKeys()).containsExactly(KEY);
        assertThat(gemini.generateKeys()).containsExactly(KEY);

        String status = as(s, get("/api/credits/api-key")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(status).doesNotContain(KEY).contains("\"registered\":true");
        as(s, get("/api/credits/api-key")).andExpect(header().string("Cache-Control", "private, no-store"));
    }

    /** [2] DB 에는 평문이 없고 암호문과 IV 만 있다 */
    @Test
    void theDatabaseHoldsOnlyCiphertext() throws Exception {
        var s = newUser();
        registerKey(s, KEY).andExpect(status().isOk());
        var row = jdbc.queryForMap("select ciphertext, iv, key_version, last4 from user_api_key where user_id = ?", idOf(s));
        byte[] cipher = (byte[]) row.get("ciphertext");
        assertThat(new String(cipher, java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(KEY).doesNotContain("AIza");
        assertThat(((byte[]) row.get("iv"))).hasSize(12);
        assertThat(((Number) row.get("key_version")).intValue()).isEqualTo(1);
    }

    /** [3] 다시 등록하면 같은 행이 교체된다 (사용자당 한 건) */
    @Test
    void registeringAgainReplacesTheKey() throws Exception {
        var s = newUser();
        registerKey(s, KEY).andExpect(status().isOk());
        registerKey(s, KEY2).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from user_api_key where user_id = ?", Integer.class, idOf(s))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select last4 from user_api_key where user_id = ?", String.class, idOf(s))).isEqualTo(KEY2.substring(KEY2.length() - 4));
    }

    /** [4] 형식이 틀린 키는 구글을 부르기 전에 거절한다 */
    @Test
    void aMalformedKeyIsRejectedBeforeCallingGoogle() throws Exception {
        var s = newUser();
        for (String bad : new String[]{"", "short", "has space in the key 1234567890", "한글키한글키한글키한글키한글키한글키한글키한글"}) {
            registerKey(s, bad).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OWN_KEY_INVALID"));
        }
        assertThat(gemini.embedKeys()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from user_api_key where user_id = ?", Integer.class, idOf(s))).isZero();
    }

    /** [4-1] 새 형식(AQ. 로 시작하고 점이 들어감)과 기존 형식 모두 형식 검사를 통과한다 (유효성은 구글 호출이 판단) */
    @Test
    void bothKeyFormatsPassTheFormatCheck() throws Exception {
        var s = newUser();
        for (String ok : new String[]{"AQ.Ab8RN6IexampleKeyWith.Dots_and-dash1234567890", KEY}) {
            registerKey(s, ok).andExpect(status().isOk());
        }
    }

    /** [5] 구글이 거절한 키는 저장하지 않고 키 문제 코드로 알린다 (401, 403 은 주지 않는다) */
    @Test
    void aKeyGoogleRejectsIsNotStored() throws Exception {
        var s = newUser();
        gemini.fail(403, "PERMISSION_DENIED: API key not valid");
        registerKey(s, KEY).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OWN_KEY_INVALID"));
        assertThat(jdbc.queryForObject("select count(*) from user_api_key where user_id = ?", Integer.class, idOf(s))).isZero();
    }

    /** [6] 구글 한도 초과는 429 OWN_KEY_RATE_LIMIT 로 알리고 저장하지 않는다 */
    @Test
    void aRateLimitedKeyIsNotStored() throws Exception {
        var s = newUser();
        gemini.fail(429, "quota exceeded");
        registerKey(s, KEY).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("OWN_KEY_RATE_LIMIT"));
        assertThat(jdbc.queryForObject("select count(*) from user_api_key where user_id = ?", Integer.class, idOf(s))).isZero();
    }

    /** [7] 삭제하면 행이 사라지고 상태가 미등록이 된다 (없어도 성공) */
    @Test
    void deletingRemovesTheKey() throws Exception {
        var s = newUser();
        registerKey(s, KEY).andExpect(status().isOk());
        as(s, delete("/api/credits/api-key")).andExpect(status().isOk()).andExpect(jsonPath("$.registered").value(false));
        as(s, delete("/api/credits/api-key")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from user_api_key where user_id = ?", Integer.class, idOf(s))).isZero();
    }

    /** [8] 계정을 삭제하면 키도 함께 삭제된다 (외래키 cascade, 보관 기간은 탈퇴까지) */
    @Test
    void deletingTheAccountDeletesTheKey() throws Exception {
        var s = newUser();
        long id = idOf(s);
        registerKey(s, KEY).andExpect(status().isOk());
        as(s, delete("/api/auth/me")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from user_api_key where user_id = ?", Integer.class, id)).isZero();
    }

    /** [9] 로그인하지 않으면 접근할 수 없다 */
    @Test
    void itNeedsALogin() throws Exception {
        mvc.perform(get("/api/credits/api-key")).andExpect(status().isUnauthorized());
        mvc.perform(jsonBody(put("/api/credits/api-key"), Map.of("apiKey", KEY))).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/credits/api-key")).andExpect(status().isUnauthorized());
    }

    /** [10] 요청 객체의 문자열 표현에 키가 없다 (요청 로그에 남지 않게) */
    @Test
    void theRequestObjectHidesTheKeyInToString() {
        assertThat(new UserKeyController.RegisterRequest(KEY, "v1").toString()).doesNotContain(KEY);
    }
}
