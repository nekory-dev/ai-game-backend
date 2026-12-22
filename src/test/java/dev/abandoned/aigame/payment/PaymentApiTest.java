package dev.abandoned.aigame.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.auth.repository.UserRepository;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 상점과 크레딧 API (/api/payments, /api/credits): 인증, 주문부터 승인까지의 흐름, 무료 크레딧 수령, 비밀이 응답에 없음. */
class PaymentApiTest extends PaymentTestSupport {

    @Autowired UserRepository users;

    private long idOf(Session s) { return users.findByEmail(s.email()).orElseThrow().getId(); }

    private String body(org.springframework.test.web.servlet.ResultActions r) throws Exception { return r.andReturn().getResponse().getContentAsString(); }

    /** [1] 로그인 없이는 상점과 크레딧 API 모두 401 */
    @Test
    void everythingNeedsALogin() throws Exception {
        mvc.perform(get("/api/payments/config")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/payments/orders").contentType("application/json").content("{\"productCode\":\"charge-1\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/credits")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/credits/free/claim")).andExpect(status().isUnauthorized());
    }

    /** [2] 설정 응답: 상품 6개 중 최소 상품만 열려 있고, 캐시되지 않으며 비밀 키는 없다 */
    @Test
    void configShowsProductsWithoutSecrets() throws Exception {
        var u = newUser();
        var res = as(u, get("/api/payments/config")).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.provider").value("fake"))
                .andExpect(jsonPath("$.products.length()").value(6)).andExpect(jsonPath("$.products[0].credits").value(10))
                .andExpect(jsonPath("$.products[0].enabled").value(true)).andExpect(jsonPath("$.products[1].enabled").value(false))
                .andExpect(jsonPath("$.products[5].credits").value(1_000_000));
        assertThat(body(res)).doesNotContain("TOP-SECRET-DO-NOT-LEAK");
    }

    /** [3] 주문 -> 승인 -> 잔액 반영, 내역에는 결제 키가 없다 */
    @Test
    void orderConfirmAndBalance() throws Exception {
        var u = newUser();
        track(idOf(u));
        JsonNode order = json.readTree(body(as(u, jsonBody(post("/api/payments/orders"), Map.of("productCode", "charge-1"))).andExpect(status().isOk())));
        assertThat(order.get("amountKrw").asLong()).isEqualTo(1);
        String orderId = order.get("orderId").stringValue();

        as(u, jsonBody(post("/api/payments/confirm"), Map.of("paymentKey", "fake_" + UUID.randomUUID(), "orderId", orderId, "amount", 1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.balance").value(10));

        as(u, get("/api/credits")).andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(10)).andExpect(jsonPath("$.history[0].type").value("CHARGE"));
        String orders = body(as(u, get("/api/payments/orders")).andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("APPROVED")));
        assertThat(orders).doesNotContain("paymentKey").doesNotContain("fake_");
    }

    /** [4] 막아둔 상품 주문은 403, 금액을 조작한 승인은 400 */
    @Test
    void disabledProductsAndTamperedAmountsAreRefused() throws Exception {
        var u = newUser();
        track(idOf(u));
        as(u, jsonBody(post("/api/payments/orders"), Map.of("productCode", "charge-100000"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRODUCT_DISABLED"));

        JsonNode order = json.readTree(body(as(u, jsonBody(post("/api/payments/orders"), Map.of("productCode", "charge-1"))).andExpect(status().isOk())));
        as(u, jsonBody(post("/api/payments/confirm"), Map.of("paymentKey", "fake_x", "orderId", order.get("orderId").stringValue(), "amount", 100_000)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AMOUNT_MISMATCH"));
        as(u, get("/api/credits")).andExpect(jsonPath("$.balance").value(0));
    }

    /** [5] 무료 크레딧: 수령 전에는 잔액이 늘지 않고, 직접 받으면 3,000 크레딧, 두 번째는 0 */
    @Test
    void freeCreditsMustBeClaimedByHand() throws Exception {
        var u = newUser();
        track(idOf(u));
        as(u, get("/api/credits")).andExpect(jsonPath("$.balance").value(0)).andExpect(jsonPath("$.free.credits").value(3000))
                .andExpect(jsonPath("$.free.months.length()").value(1));
        as(u, post("/api/credits/free/claim")).andExpect(status().isOk()).andExpect(jsonPath("$.granted").value(3000)).andExpect(jsonPath("$.balance").value(3000));
        as(u, post("/api/credits/free/claim")).andExpect(status().isOk()).andExpect(jsonPath("$.granted").value(0)).andExpect(jsonPath("$.balance").value(3000));
        as(u, get("/api/credits")).andExpect(jsonPath("$.free.credits").value(0));
    }

    /** [6] 남의 주문 번호로 승인하면 404 이고 주문자의 잔액은 그대로 */
    @Test
    void otherPlayersCannotConfirmMyOrder() throws Exception {
        var owner = newUser();
        var thief = newUser();
        track(idOf(owner));
        track(idOf(thief));
        JsonNode order = json.readTree(body(as(owner, jsonBody(post("/api/payments/orders"), Map.of("productCode", "charge-1"))).andExpect(status().isOk())));
        as(thief, jsonBody(post("/api/payments/confirm"), Map.of("paymentKey", "fake_t", "orderId", order.get("orderId").stringValue(), "amount", 1)))
                .andExpect(status().isNotFound());
        as(owner, get("/api/credits")).andExpect(jsonPath("$.balance").value(0));
    }
}
