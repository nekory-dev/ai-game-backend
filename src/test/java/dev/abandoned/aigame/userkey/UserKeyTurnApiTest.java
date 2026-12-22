package dev.abandoned.aigame.userkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.budget.BudgetGuard;
import dev.abandoned.aigame.budget.Pricing;
import dev.abandoned.aigame.budget.UsageLog;
import dev.abandoned.aigame.budget.UsageLogRepository;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.entity.LedgerType;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 크레딧 소진 시 이용자 키로 진행하는 턴 전체 검증 (사용자 키와 크레딧 모두 켜짐, 모델은 가짜).
 * 핵심: 이용자 키 문맥이 서사, 상태, 임베딩(응답 뒤 백그라운드 포함), 캐시 생성까지 이어지고, 크레딧 차감과 서비스 한도 합계에서 빠지는지.
 */
@Import(FakeGeminiConfig.class)
@TestPropertySource(properties = {"app.user-key.enabled=true", "app.user-key.encryption-key=" + ApiKeyVaultTest.MASTER, "app.credit.enabled=true"})
class UserKeyTurnApiTest extends ApiTestBase {

    static final String KEY = UserKeyApiTest.KEY;

    @Autowired FakeGeminiGateway gemini;
    @Autowired UserRepository users;
    @Autowired CreditService credits;
    @Autowired UsageLogRepository usage;
    @Autowired BudgetGuard guard;
    @Autowired AppProperties props;
    @Autowired JdbcTemplate jdbc;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트",
            "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.",
            "initialTier", 45);

    @BeforeEach
    void reset() { gemini.reset(); }

    private long idOf(Session s) { return users.findByEmail(s.email()).orElseThrow().getId(); }

    private static String statusJson() {
        return "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":90,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
                + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"한 줄 기록\"],\"npcMemory\":[]}";
    }

    /** [1] 크레딧을 충전하고 새 게임을 만든 사용자 (게임 생성도 한도 검사를 거친다) */
    private record Player(Session session, long id, String gameId) {}

    private Player playerWithGame(long amount) throws Exception {
        Session s = newUser();
        long id = idOf(s);
        credits.credit(id, amount, LedgerType.CHARGE, "test", UUID.randomUUID().toString(), "시험 충전");
        var res = as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated()).andReturn();
        return new Player(s, id, json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue());
    }

    /** [2] 잔액을 정확히 0 으로 만든다 (0 이면 새 호출을 허용하지 않는 상태) */
    private void drain(Player p) {
        long balance = credits.balance(p.id());
        if (balance > 0) credits.debit(p.id(), balance, LedgerType.ADJUST, "test", UUID.randomUUID().toString(), "시험 소진");
        assertThat(credits.balance(p.id())).isZero();
    }

    private void registerKey(Player p) throws Exception {
        as(p.session(), jsonBody(put("/api/credits/api-key"), Map.of("apiKey", KEY, "termsVersion", "any"))).andExpect(status().isOk());
        gemini.reset();   // 검증 호출 기록은 비운다 (턴의 호출만 보기 위해)
    }

    private org.springframework.test.web.servlet.ResultActions turn(Player p) throws Exception {
        return as(p.session(), jsonBody(post("/api/game/sessions/" + p.gameId() + "/turn"), Map.of("message", "문을 연다")));
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 8000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(50);
        assertThat(condition.getAsBoolean()).as("조건이 시간 안에 충족되지 않음").isTrue();
    }

    /** [3] 크레딧이 없고 키도 없으면 게임을 진행할 수 없고 전용 코드로 안내한다 (모델 호출 없음) */
    @Test
    void noCreditsAndNoKeyBlocksTheGame() throws Exception {
        var p = playerWithGame(5000);
        drain(p);
        gemini.reset();
        turn(p).andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("OWN_KEY_REQUIRED"));
        assertThat(gemini.calls()).isEmpty();
    }

    /** [4] 크레딧이 없고 키가 있으면 서사, 상태, 임베딩(백그라운드 포함), 캐시 생성이 모두 이용자 키로 나가고 크레딧은 그대로다 */
    @Test
    void withNoCreditsTheWholeTurnRunsOnTheUsersKey() throws Exception {
        var p = playerWithGame(5000);
        drain(p);
        registerKey(p);
        gemini.foreignCachesMissing(true);   // 이용자 프로젝트에는 서비스 키로 만든 캐시가 없다 → 새로 만든다
        gemini.answer("서사 본문입니다.");
        gemini.answer(statusJson());

        JsonNode out = json.readTree(turn(p).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(out.has("turnError")).isFalse();

        assertThat(gemini.generateKeys()).hasSize(2).containsOnly(KEY);       // 서사, 상태
        assertThat(gemini.cacheKeys()).isNotEmpty().containsOnly(KEY);          // 컨텍스트 캐시도 이용자 키로 (보관료는 이용자 계정)
        await(() -> gemini.embedKeys().size() >= 2);                            // 검색 질의 + 응답 뒤 기억 저장 (백그라운드 스레드)
        assertThat(gemini.embedKeys()).containsOnly(KEY);

        await(() -> jdbc.queryForObject("select count(*) from usage_log where user_id = ? and pass_no = 5", Integer.class, p.id()) >= 2);
        assertThat(jdbc.queryForList("select distinct key_source from usage_log where user_id = ?", String.class, p.id())).containsExactly("USER");
        assertThat(credits.balance(p.id())).isZero();                           // 크레딧 차감 없음
        assertThat(jdbc.queryForObject("select count(*) from credit_ledger where user_id = ? and type = 'USAGE'", Integer.class, p.id())).isZero();
    }

    /** [5] 크레딧이 남아 있으면 키를 등록했어도 서비스 키로 진행하고 크레딧을 차감한다 */
    @Test
    void withCreditsLeftTheServiceKeyIsUsed() throws Exception {
        var p = playerWithGame(5_000_000);
        registerKey(p);
        gemini.answer("서사 본문입니다.");
        gemini.answer(statusJson());

        turn(p).andExpect(status().isOk());
        assertThat(gemini.generateKeys()).hasSize(2).containsOnlyNulls();
        await(() -> gemini.embedKeys().size() >= 2);
        assertThat(gemini.embedKeys()).containsOnlyNulls();
        assertThat(jdbc.queryForList("select distinct key_source from usage_log where user_id = ?", String.class, p.id())).containsExactly("SERVER");
        assertThat(credits.balance(p.id())).isLessThan(5_000_000);
    }

    /** [6] 이용자 키가 거절되면 서비스 키 문구가 아니라 키 문제 코드로 알린다 (이야기는 그대로, 오류 턴) */
    @Test
    void aRejectedUserKeyIsReportedAsAKeyProblem() throws Exception {
        var p = playerWithGame(5000);
        drain(p);
        registerKey(p);
        gemini.fail(403, "PERMISSION_DENIED: API key not valid");

        JsonNode out = json.readTree(turn(p).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(out.path("turnError").path("code").asString("")).isEqualTo("OWN_KEY_INVALID");
        assertThat(out.path("turnError").path("message").asString("")).doesNotContain("서버").doesNotContain(KEY);
    }

    /** [7] 이용자 키 호출 비용은 서비스 한도 합계(일, 월)에 들어가지 않는다 */
    @Test
    void userKeyUsageIsLeftOutOfTheServiceTotals() throws Exception {
        Session s = newUser();
        long id = idOf(s);
        long from = System.currentTimeMillis() - 1000;
        long before = usage.sumOfPlayers(from);
        long beforeUser = usage.sumOfUser(id, from);
        var tokens = new Pricing.Tokens(1, 0, 1, 0);
        var server = usage.save(new UsageLog(id, "s-" + id, 1, "gemini-3.5-flash", tokens, 111, System.currentTimeMillis(), "SERVER"));
        var user = usage.save(new UsageLog(id, "s-" + id, 1, "gemini-3.5-flash", tokens, 999_999, System.currentTimeMillis(), "USER"));
        try {
            assertThat(usage.sumOfPlayers(from) - before).isEqualTo(111);
            assertThat(usage.sumOfUser(id, from) - beforeUser).isEqualTo(111);
        } finally {
            usage.deleteAll(List.of(server, user));
        }
    }

    /** [8] 크레딧이 소진된 키 보유자는 서비스 월 한도에 막히지 않고, 키가 없는 사용자는 서비스 한도에 먼저 막힌다 */
    @Test
    void theServiceMonthlyCapDoesNotBlockSomeoneUsingTheirOwnKey() throws Exception {
        var withKey = playerWithGame(5000);
        var withoutKey = playerWithGame(5000);
        registerKey(withKey);
        drain(withKey);
        drain(withoutKey);
        var cap = props.getBudget().getMonthlyTotalKrw();
        UsageLog big = null;
        try {
            props.getBudget().setMonthlyTotalKrw(1);   // 서비스 월 한도를 1원으로 낮춘다
            Session other = newUser();
            big = usage.save(new UsageLog(idOf(other), "s-cap", 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), 50_000_000L,
                    System.currentTimeMillis(), "SERVER"));
            assertThat(guard.check(withKey.id())).isEqualTo(KeyRoute.USER);
            assertThat(guard.peek(withKey.id())).isEqualTo(KeyRoute.USER);
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> guard.check(withoutKey.id())))
                    .isInstanceOf(dev.abandoned.aigame.common.ApiException.class).extracting(e -> ((dev.abandoned.aigame.common.ApiException) e).status().value()).isEqualTo(503);
        } finally {
            props.getBudget().setMonthlyTotalKrw(cap);
            if (big != null) usage.delete(big);
        }
    }

    /** [9] 크레딧이 남아 있으면 한도 검사 경로는 SERVER, 키 없는 소진 사용자는 OWN_KEY_REQUIRED 다 */
    @Test
    void routesFollowTheBalanceAndTheKey() throws Exception {
        var p = playerWithGame(5000);
        assertThat(guard.check(p.id())).isEqualTo(KeyRoute.SERVER);
        drain(p);
        assertThat(guard.peek(p.id())).isEqualTo(KeyRoute.SERVER);   // 키가 없으면 peek 는 서비스 키 경로 (이미 시작된 턴의 연속)
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> guard.check(p.id())))
                .isInstanceOf(dev.abandoned.aigame.common.ApiException.class).extracting(e -> ((dev.abandoned.aigame.common.ApiException) e).code()).isEqualTo("OWN_KEY_REQUIRED");
    }
}
