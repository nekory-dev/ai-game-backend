package dev.abandoned.aigame.payment.controller;

import dev.abandoned.aigame.payment.dto.PaymentDtos.ConfirmRequest;
import dev.abandoned.aigame.payment.dto.PaymentDtos.CreateOrderRequest;
import dev.abandoned.aigame.payment.dto.PaymentDtos.OrderView;
import dev.abandoned.aigame.payment.dto.PaymentDtos.PaymentResult;
import dev.abandoned.aigame.payment.dto.PaymentDtos.PublicConfig;
import dev.abandoned.aigame.payment.service.PaymentService;
import dev.abandoned.aigame.security.AuthUser;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 상점 API (/api/payments). 금액은 서버가 주문에 저장한 값만 믿고, 응답에 비밀 키와 결제 키 전체는 없다. */
@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    /** [1] GET /api/payments/config - 상점 설정 (켜짐 여부, 상품, 시험 결제 상한 도달 여부) */
    @GetMapping("/config")
    ResponseEntity<PublicConfig> config() {
        return noStore(payments.config());
    }

    /** [2] POST /api/payments/orders - 충전 주문 생성 */
    @PostMapping("/orders")
    ResponseEntity<OrderView> create(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CreateOrderRequest body) {
        return noStore(payments.createOrder(user.id(), body.productCode()));
    }

    /** [3] POST /api/payments/confirm - 결제 승인과 크레딧 지급 */
    @PostMapping("/confirm")
    ResponseEntity<PaymentResult> confirm(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody ConfirmRequest body) {
        return noStore(payments.confirm(user.id(), body.paymentKey(), body.orderId(), body.amount()));
    }

    /** [4] GET /api/payments/orders - 내 결제 내역 */
    @GetMapping("/orders")
    ResponseEntity<List<OrderView>> mine(@AuthenticationPrincipal AuthUser user, @RequestParam(name = "limit", defaultValue = "20") int limit) {
        return noStore(payments.myOrders(user.id(), limit));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(body);
    }
}
