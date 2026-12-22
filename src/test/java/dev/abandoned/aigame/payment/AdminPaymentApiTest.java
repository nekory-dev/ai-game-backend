package dev.abandoned.aigame.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.admin.AdminJwt;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.payment.dto.PaymentDtos.OrderView;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 관리자 결제 API: 결제 목록, 환불, 크레딧 수동 지급과 원장 조회. 변경은 감사 로그에 남고 응답에 결제 키와 비밀이 없다. */
@TestPropertySource(properties = {"app.admin.host=admin.test", "app.admin.jwt-secret=admin-test-secret-0123456789-abcdefghijklmnopqrstuvwxyz-ABCDEF"})
class AdminPaymentApiTest extends PaymentTestSupport {

    private static final String HOST = "admin.test";

    @Autowired UserRepository users;

    private long idOf(String email) { return users.findByEmail(email).orElseThrow().getId(); }

    private Cookie adminCookie() throws Exception {
        var s = newUser();
        jdbc.update("update users set role = 'admin' where id = ?", idOf(s.email()));
        return mvc.perform(jsonBody(post("/api/admin/auth/login"), Map.of("email", s.email(), "password", "password123")).header("Host", HOST))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(AdminJwt.COOKIE);
    }

    private ResultActions asAdmin(Cookie c, MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.header("Host", HOST).cookie(c));
    }

    private long auditCount(String action) {
        return jdbc.queryForObject("select count(*) from admin_audit_log where action = ?", Long.class, action);
    }

    /** [1] 관리자 세션이 없으면 결제 API 는 401, 일반 호스트에서는 404 */
    @Test
    void paymentRoutesAreAdminOnly() throws Exception {
        mvc.perform(get("/api/admin/payments").header("Host", HOST)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/payments").header("Host", "example.com")).andExpect(status().isNotFound());
        var player = newUser();
        mvc.perform(get("/api/admin/payments").header("Host", HOST).cookie(player.cookie())).andExpect(status().isUnauthorized());
    }

    /** [2] 결제 목록은 상태로 거를 수 있고 결제 키와 비밀 값은 없다 */
    @Test
    void listsPaymentsWithoutKeys() throws Exception {
        Cookie admin = adminCookie();
        long u = newUserId();
        OrderView paid = buyMinimum(u);
        payments.createOrder(u, "charge-1");

        String all = asAdmin(admin, get("/api/admin/payments")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2)).andReturn().getResponse().getContentAsString();
        assertThat(all).doesNotContain("paymentKey").doesNotContain("fake_").doesNotContain("TOP-SECRET-DO-NOT-LEAK");
        asAdmin(admin, get("/api/admin/payments").param("status", "APPROVED")).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].orderId").value(paid.orderId()));
        asAdmin(admin, get("/api/admin/payments").param("status", "bogus")).andExpect(status().isBadRequest());
    }

    /** [3] 환불: 크레딧이 회수되고 감사 로그에 남는다. 이미 크레딧을 쓴 주문은 409 이고 시도는 로그에 남는다 */
    @Test
    void refundIsAuditedAndBlockedWhenSpent() throws Exception {
        Cookie admin = adminCookie();
        long u = newUserId();
        OrderView order = buyMinimum(u);
        long before = auditCount("payment.refund");

        asAdmin(admin, jsonBody(post("/api/admin/payments/" + order.orderId() + "/refund"), Map.of("amountKrw", 1, "reason", "시험")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE")).andExpect(jsonPath("$.creditsClawed").value(10));
        assertThat(credits.balance(u)).isZero();
        assertThat(auditCount("payment.refund")).isEqualTo(before + 1);

        long v = newUserId();
        OrderView spent = buyMinimum(v);
        credits.debitForUsage(v, 9_200_000_001L, 217_391);
        asAdmin(admin, jsonBody(post("/api/admin/payments/" + spent.orderId() + "/refund"), Map.of("amountKrw", 1, "reason", "")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_SPENT"));
        assertThat(auditCount("payment.refund")).isEqualTo(before + 2);
    }

    /** [4] 크레딧 수동 지급: 감사 로그, 원장 ADJUST 기록, 계정 원장 조회. 금액 0 이하는 400 */
    @Test
    void grantAndLedgerView() throws Exception {
        Cookie admin = adminCookie();
        var player = newUser();
        long id = idOf(player.email());
        track(id);
        long before = auditCount("credit.grant");

        asAdmin(admin, jsonBody(post("/api/admin/users/" + id + "/credits"), Map.of("amountCredits", 500, "memo", "보상")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(500)).andExpect(jsonPath("$.ledger[0].type").value("ADJUST"));
        asAdmin(admin, get("/api/admin/users/" + id + "/credits")).andExpect(jsonPath("$.balance").value(500)).andExpect(jsonPath("$.ledger.length()").value(1));
        assertThat(auditCount("credit.grant")).isEqualTo(before + 1);

        asAdmin(admin, jsonBody(post("/api/admin/users/" + id + "/credits"), Map.of("amountCredits", 0, "memo", ""))).andExpect(status().isBadRequest());
        asAdmin(admin, jsonBody(post("/api/admin/users/999999999/credits"), Map.of("amountCredits", 5, "memo", ""))).andExpect(status().isNotFound());
    }
}
