package dev.abandoned.aigame.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.budget.Pricing;
import dev.abandoned.aigame.budget.UsageLog;
import dev.abandoned.aigame.budget.UsageLogRepository;
import dev.abandoned.aigame.credit.entity.CreditLedgerEntry;
import dev.abandoned.aigame.credit.entity.LedgerType;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** 크레딧을 켠 설정에서 모델 호출이 크레딧 잔액으로 허용되고 소모한 만큼 차감되는지 검증 (모델은 가짜). */
@Import(FakeGeminiConfig.class)
class BudgetCreditIntegrationTest extends PaymentTestSupport {

    @Autowired FakeGeminiGateway gemini;
    @Autowired UserRepository users;
    @Autowired UsageLogRepository logs;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트", "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.", "initialTier", 45);

    private static final String STATUS = "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
            + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[],\"relationships\":[],\"narrativeLog\":[\"한 줄 기록\"],\"npcMemory\":[]}";

    @BeforeEach
    void reset() { gemini.reset(); }

    private long idOf(Session s) { return users.findByEmail(s.email()).orElseThrow().getId(); }

    private org.springframework.test.web.servlet.ResultActions create(Session s) throws Exception {
        return as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX)));
    }

    private String newGame(Session s) throws Exception {
        var res = create(s).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
    }

    private org.springframework.test.web.servlet.ResultActions play(Session s, String id) throws Exception {
        return as(s, jsonBody(post("/api/game/sessions/" + id + "/turn"), Map.of("message", "문을 연다")));
    }

    private void claim(Session s) throws Exception { as(s, post("/api/credits/free/claim")).andExpect(status().isOk()); }

    /** [1] 크레딧이 없는 일반 계정은 게임 생성부터 402 CREDIT_REQUIRED, 모델은 호출되지 않는다 */
    @Test
    void noCreditsNoGame() throws Exception {
        var u = newUser();
        track(idOf(u));
        create(u).andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("CREDIT_REQUIRED"));
        assertThat(gemini.calls()).isEmpty();
    }

    /** [2] 무료 크레딧을 받으면 플레이할 수 있고, 한 턴이 끝나면 두 패스의 비용만큼 USAGE 로 차감 */
    @Test
    void aTurnSpendsCreditsEqualToItsCost() throws Exception {
        var u = newUser();
        long id = idOf(u);
        track(id);
        claim(u);
        String game = newGame(u);
        gemini.answer("문이 열렸다.");
        gemini.answer(STATUS);
        play(u, game).andExpect(status().isOk());

        waitFor(() -> logs.findAll().stream().filter(l -> l.getUserId() == id).count() == 4);   // 서사, 상태, 임베딩 2건 (저장 임베딩은 응답 뒤 백그라운드)
        List<UsageLog> rows = logs.findAll().stream().filter(l -> l.getUserId() == id).toList();
        assertThat(rows).hasSize(4);
        List<CreditLedgerEntry> usage = credits.history(id, 20).stream().filter(e -> e.getType() == LedgerType.USAGE).toList();
        assertThat(usage).hasSize(4);
        long expected = rows.stream().mapToLong(r -> Math.max(1, (long) Math.ceil(r.getCostMicroUsd() / 1_000_000d * 1380 * 10))).sum();
        assertThat(usage.stream().mapToLong(e -> -e.getDeltaCredits()).sum()).isEqualTo(expected);
        assertThat(credits.balance(id)).isEqualTo(3000 - expected);
        assertThat(usage).extracting(CreditLedgerEntry::getRefId).containsExactlyInAnyOrderElementsOf(rows.stream().map(r -> r.getId().toString()).toList());
        for (UsageLog r : rows) jdbc.update("delete from usage_log where id = ?", r.getId());
    }

    /** [3] 잔액이 0 이 되면 턴은 402 이고 모델은 호출되지 않는다 */
    @Test
    void anEmptyBalanceStopsTheTurn() throws Exception {
        var u = newUser();
        long id = idOf(u);
        track(id);
        claim(u);
        String game = newGame(u);
        jdbc.update("update credit_account set balance_credits = 0 where user_id = ?", id);
        int before = gemini.calls().size();
        play(u, game).andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("CREDIT_REQUIRED"));
        assertThat(gemini.calls()).hasSize(before);
    }

    /** [4] 크레딧을 쓰는 동안은 일일 300원 한도가 적용되지 않는다 (잔액이 있으면 계속 플레이) */
    @Test
    void theDailyLimitNoLongerApplies() throws Exception {
        var u = newUser();
        long id = idOf(u);
        track(id);
        claim(u);
        String game = newGame(u);
        var filler = logs.save(new UsageLog(id, "filler", 1, "gemini-3.5-flash", new Pricing.Tokens(1, 0, 1, 0), 400_000, System.currentTimeMillis()));
        gemini.answer("문이 열렸다.");
        gemini.answer(STATUS);
        play(u, game).andExpect(status().isOk());
        jdbc.update("delete from usage_log where user_id = ?", id);
        assertThat(filler.getId()).isNotNull();
    }

    /** [5] 관리자도 크레딧이 차감되지만 잔액이 0 이하여도 막히지 않고, 관리자 비용은 서비스 월 한도 합계에 들어가지 않는다 */
    @Test
    void anAdminIsChargedButNeverBlocked() throws Exception {
        var u = newUser();
        long id = idOf(u);
        track(id);
        jdbc.update("update users set role = 'admin' where id = ?", id);
        String game = newGame(u);
        long playersBefore = logs.sumOfPlayers(0L);

        gemini.answer("문이 열렸다.");
        gemini.answer(STATUS);
        play(u, game).andExpect(status().isOk());
        waitFor(() -> credits.history(id, 20).size() == 4);
        assertThat(credits.history(id, 20)).extracting(CreditLedgerEntry::getType).containsOnly(LedgerType.USAGE).hasSize(4);
        long afterFirst = credits.balance(id);
        assertThat(afterFirst).isNegative();

        gemini.answer("다음 장면.");
        gemini.answer(STATUS);
        play(u, game).andExpect(status().isOk());          // 잔액이 음수여도 계속 플레이
        assertThat(credits.balance(id)).isLessThan(afterFirst);
        assertThat(logs.sumOfPlayers(0L)).isEqualTo(playersBefore);   // 관리자 비용은 월 한도 합계에서 제외
        waitFor(() -> credits.history(id, 20).size() == 8);          // 두 번째 턴의 저장 임베딩 기록까지 끝난 뒤 정리
        jdbc.update("delete from usage_log where user_id = ?", id);
    }

    /** 백그라운드 작업(저장 임베딩 비용 기록)이 끝나길 최대 5초 기다림 */
    private static void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out waiting for a background task");
            Thread.sleep(25);
        }
    }
}
