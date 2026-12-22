package dev.abandoned.aigame.payment.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.entity.LedgerType;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.payment.dto.PaymentDtos.OrderView;
import dev.abandoned.aigame.payment.dto.PaymentDtos.PaymentResult;
import dev.abandoned.aigame.payment.dto.PaymentDtos.ProductView;
import dev.abandoned.aigame.payment.dto.PaymentDtos.PublicConfig;
import dev.abandoned.aigame.payment.dto.PaymentDtos.RefundResult;
import dev.abandoned.aigame.payment.entity.OrderStatus;
import dev.abandoned.aigame.payment.entity.PaymentOrder;
import dev.abandoned.aigame.payment.entity.PaymentRefund;
import dev.abandoned.aigame.payment.gateway.PaymentGateway;
import dev.abandoned.aigame.payment.gateway.PaymentGatewayException;
import dev.abandoned.aigame.payment.repository.PaymentOrderRepository;
import dev.abandoned.aigame.payment.repository.PaymentRefundRepository;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 충전 주문, 승인, 환불. 승인과 크레딧 지급은 주문 번호 기준으로 멱등이다.
 * 결제 흐름. 외부 결제사 호출 동안 DB 트랜잭션을 잡지 않도록 이 클래스는 트랜잭션을 걸지 않고, 크레딧 지급은 CreditService 의
 * 별도 트랜잭션(주문 번호로 멱등)에서 수행한다. 지급 뒤 주문 상태 저장 전에 서버가 죽어도 대사가 같은 주문 번호로 다시 지급을 시도하지만 중복되지 않는다.
 * 승인과 환불은 한 인스턴스 안에서 직렬화한다 (단일 인스턴스 전제).
 */
@Service
public class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    static final long OPEN_ORDER_WINDOW_MS = 60 * 60 * 1000L;
    static final int MAX_OPEN_ORDERS = 20;
    static final long STALE_AFTER_MS = 30 * 60 * 1000L;
    static final Set<OrderStatus> APPROVED_STATES = EnumSet.of(OrderStatus.APPROVED, OrderStatus.REFUNDED, OrderStatus.PARTIAL_REFUNDED);

    private final AppProperties.Payment cfg;
    private final PaymentOrderRepository orders;
    private final PaymentRefundRepository refunds;
    private final PaymentGateway gateway;
    private final ProductCatalog catalog;
    private final CreditService credits;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();

    @Autowired
    public PaymentService(AppProperties props, PaymentOrderRepository orders, PaymentRefundRepository refunds, PaymentGateway gateway,
                              ProductCatalog catalog, CreditService credits) {
        this(props, orders, refunds, gateway, catalog, credits, Clock.systemUTC());
    }

    /** 테스트에서 시각을 고정하기 위한 생성자. */
    public PaymentService(AppProperties props, PaymentOrderRepository orders, PaymentRefundRepository refunds, PaymentGateway gateway,
                              ProductCatalog catalog, CreditService credits, Clock clock) {
        this.cfg = props.getPayment();
        this.orders = orders;
        this.refunds = refunds;
        this.gateway = gateway;
        this.catalog = catalog;
        this.credits = credits;
        this.clock = clock;
    }

    /** [1] 상점 화면 설정 (켜짐 여부, 상품 목록, 시험 결제 상한 도달 여부) */
    public PublicConfig config() {
        if (!cfg.isEnabled()) return new PublicConfig(false, cfg.getProvider(), "", false, List.of());
        return new PublicConfig(true, gateway.name(), cfg.getClientKey(), fakeLimitReached(), catalog.all());
    }

    /** [2] 충전 주문 생성 (금액은 서버가 상품에서 정함) */
    public OrderView createOrder(long userId, String productCode) {
        requireEnabled();
        ProductView product = catalog.require(productCode);
        assertFakeBudget(product.priceKrw());
        long now = clock.millis();
        if (orders.countByUserIdAndStatusAndCreatedAtAfter(userId, OrderStatus.CREATED, now - OPEN_ORDER_WINDOW_MS) >= MAX_OPEN_ORDERS) {
            throw ApiException.of(HttpStatus.TOO_MANY_REQUESTS, "error.payment_too_many_pending");
        }
        PaymentOrder order = orders.save(new PaymentOrder(UUID.randomUUID().toString(), userId, product.code(), product.priceKrw(), product.credits(), gateway.name(), now));
        return view(order);
    }

    /** [3] 결제 승인과 크레딧 지급 (이미 승인된 주문은 같은 결과를 반환) */
    public PaymentResult confirm(long userId, String paymentKey, String orderId, long amountKrw) {
        requireEnabled();
        lock.lock();
        try {
            PaymentOrder order = orders.findByOrderId(orderId).filter(o -> o.getUserId() == userId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found."));
            if (order.getStatus().wasApproved()) {
                if (!Objects.equals(order.getPaymentKey(), paymentKey)) throw ApiException.of(HttpStatus.CONFLICT, "error.order_processed", "ORDER_CLOSED");
                return result(order);
            }
            if (order.getStatus() != OrderStatus.CREATED) throw ApiException.of(HttpStatus.CONFLICT, "error.order_closed", "ORDER_CLOSED");
            if (order.getAmountKrw() != amountKrw) throw ApiException.of(HttpStatus.BAD_REQUEST, "error.amount_mismatch", "AMOUNT_MISMATCH");
            assertFakeBudget(order.getAmountKrw());

            order.attachPaymentKey(paymentKey, clock.millis());
            try {
                orders.save(order);
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                throw ApiException.of(HttpStatus.CONFLICT, "error.payment_key_used", "ORDER_CLOSED");
            }

            PaymentGateway.ConfirmResult confirmed;
            try {
                confirmed = gateway.confirm(paymentKey, orderId, amountKrw);
            } catch (PaymentGatewayException e) {
                if (e.retryable()) throw ApiException.of(HttpStatus.BAD_GATEWAY, "error.payment_uncertain", "PAYMENT_UNCERTAIN");
                order.markFailed(e.code(), e.getMessage(), clock.millis());
                orders.save(order);
                throw ApiException.of(HttpStatus.PAYMENT_REQUIRED, "error.payment_failed", "PAYMENT_FAILED");
            }
            if (confirmed.amountKrw() != order.getAmountKrw() || !orderId.equals(confirmed.orderId())) {
                log.error("결제사 응답이 주문과 다름 (order={})", orderId);
                throw ApiException.of(HttpStatus.BAD_GATEWAY, "error.payment_uncertain", "PAYMENT_UNCERTAIN");
            }
            return approve(order, confirmed.method(), confirmed.receiptUrl());
        } finally {
            lock.unlock();
        }
    }

    /** [4] 내 결제 내역 */
    public List<OrderView> myOrders(long userId, int limit) {
        return orders.findByUserIdOrderByIdDesc(userId, PageRequest.of(0, clamp(limit))).stream().map(this::view).toList();
    }

    /** [5] 결제 내역 조회 (관리자, status 가 비어 있으면 전체) */
    public List<OrderView> orders(String status, int limit) {
        var page = PageRequest.of(0, clamp(limit));
        List<PaymentOrder> rows;
        if (status == null || status.isBlank()) {
            rows = orders.findAllByOrderByIdDesc(page);
        } else {
            OrderStatus s;
            try {
                s = OrderStatus.valueOf(status.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown status.");
            }
            rows = orders.findByStatusOrderByIdDesc(s, page);
        }
        return rows.stream().map(this::view).toList();
    }

    /** [6] 환불 (관리자): 크레딧 회수, 결제사 취소 순으로 진행하고 취소가 실패하면 회수를 되돌린다 */
    public RefundResult refund(long adminId, String orderId, long amountKrw, String reason) {
        lock.lock();
        try {
            PaymentOrder order = orders.findByOrderId(orderId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found."));
            if (!order.getStatus().wasApproved() || order.getPaymentKey() == null) {
                throw ApiException.of(HttpStatus.CONFLICT, "error.not_refundable", "NOT_REFUNDABLE");
            }
            long refunded = refunds.refundedKrw(orderId);
            long remaining = order.getAmountKrw() - refunded;
            if (amountKrw <= 0 || amountKrw > remaining) {
                throw ApiException.of(HttpStatus.BAD_REQUEST, "error.refund_amount", "REFUND_AMOUNT", java.util.Map.of("amount", String.valueOf(remaining)));
            }
            boolean full = amountKrw == remaining;
            long clawed = refunds.clawedCredits(orderId);
            long refundCredits = full ? order.getGrantedCredits() - clawed : Math.round((double) order.getGrantedCredits() * amountKrw / order.getAmountKrw());

            long now = clock.millis();
            PaymentRefund refund = refunds.save(new PaymentRefund(orderId, amountKrw, refundCredits, reason, adminId, now));
            try {
                credits.debit(order.getUserId(), refundCredits, LedgerType.REFUND, "refund", Long.toString(refund.getId()), "환불 " + orderId);
            } catch (ApiException e) {
                refund.markFailed();
                refunds.save(refund);
                throw ApiException.of(HttpStatus.CONFLICT, "error.already_spent", "ALREADY_SPENT");
            }
            try {
                PaymentGateway.CancelResult cancelled = gateway.cancel(order.getPaymentKey(), amountKrw, reason == null ? "" : reason);
                refund.markDone(cancelled.cancelKey());
                refunds.save(refund);
            } catch (PaymentGatewayException e) {
                credits.credit(order.getUserId(), refundCredits, LedgerType.ADJUST, "refund-undo", Long.toString(refund.getId()), "환불 실패 복구 " + orderId);
                refund.markFailed();
                refunds.save(refund);
                throw ApiException.of(HttpStatus.BAD_GATEWAY, "error.refund_failed", "REFUND_FAILED");
            }
            order.markRefunded(full, clock.millis());
            orders.save(order);
            return new RefundResult(refund.getId(), orderId, amountKrw, refundCredits, refund.getStatus());
        } finally {
            lock.unlock();
        }
    }

    /** [7] 오래된 미결제 주문 정리 (결제사에 조회해 승인된 건은 복구, 나머지는 만료) */
    public int reconcileStaleOrders() {
        if (!cfg.isEnabled()) return 0;
        lock.lock();
        try {
            int handled = 0;
            for (PaymentOrder order : orders.findByStatusAndCreatedAtBefore(OrderStatus.CREATED, clock.millis() - STALE_AFTER_MS)) {
                try {
                    boolean recovered = false;
                    if (order.getPaymentKey() != null) {
                        PaymentGateway.PaymentInfo info = gateway.lookup(order.getPaymentKey());
                        if ("DONE".equals(info.status()) && info.amountKrw() == order.getAmountKrw()) {
                            approve(order, null, null);
                            recovered = true;
                        }
                    }
                    if (!recovered) {
                        order.markExpired(clock.millis());
                        orders.save(order);
                    }
                    handled++;
                } catch (PaymentGatewayException e) {
                    if (e.retryable()) continue;   // 결과가 불명확하면 다음 주기에 다시
                    order.markExpired(clock.millis());
                    orders.save(order);
                    handled++;
                } catch (RuntimeException e) {
                    log.warn("주문 정리 실패 (order={})", order.getOrderId(), e);
                }
            }
            return handled;
        } finally {
            lock.unlock();
        }
    }

    /** [8] 크레딧 지급 후 주문을 승인 상태로 저장 (지급은 주문 번호로 멱등) */
    private PaymentResult approve(PaymentOrder order, String method, String receiptUrl) {
        credits.credit(order.getUserId(), order.getGrantedCredits(), LedgerType.CHARGE, "order", order.getOrderId(), "충전 " + order.getProductCode());
        order.markApproved(order.getPaymentKey(), method, receiptUrl, clock.millis());
        orders.save(order);
        return result(order);
    }

    private PaymentResult result(PaymentOrder order) {
        return new PaymentResult(order.getOrderId(), order.getStatus().name(), order.getGrantedCredits(), credits.balance(order.getUserId()));
    }

    private OrderView view(PaymentOrder o) {
        String name = cfg.getProducts().stream().filter(p -> p.getCode().equals(o.getProductCode())).map(AppProperties.Product::getName).findFirst().orElse(o.getProductCode());
        return new OrderView(o.getOrderId(), o.getUserId(), o.getProductCode(), name, o.getAmountKrw(), o.getGrantedCredits(), o.getStatus().name(), o.getProvider(),
                o.getMethod(), o.getReceiptUrl(), o.getCreatedAt());
    }

    private void requireEnabled() {
        if (!cfg.isEnabled()) throw new ApiException(HttpStatus.NOT_FOUND, "Payments are disabled.");
    }

    private boolean isFake() {
        return "fake".equals(gateway.name());
    }

    /** 가짜 결제사의 전체 횟수와 금액 상한에 이미 도달했는지 */
    private boolean fakeLimitReached() {
        return isFake() && (orders.countByProviderAndStatusIn(gateway.name(), APPROVED_STATES) >= cfg.getFakeMaxPayments()
                || orders.sumAmountKrw(gateway.name(), APPROVED_STATES) >= cfg.getFakeMaxTotalKrw());
    }

    /** 가짜 결제사로 이번 결제를 더하면 상한(횟수, 금액)을 넘는지 확인. 넘으면 409 PAYMENT_LIMIT_REACHED */
    private void assertFakeBudget(long additionalKrw) {
        if (!isFake()) return;
        long count = orders.countByProviderAndStatusIn(gateway.name(), APPROVED_STATES);
        long sum = orders.sumAmountKrw(gateway.name(), APPROVED_STATES);
        if (count >= cfg.getFakeMaxPayments() || sum + additionalKrw > cfg.getFakeMaxTotalKrw()) {
            throw ApiException.of(HttpStatus.CONFLICT, "error.payment_limit", "PAYMENT_LIMIT_REACHED");
        }
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(limit, 200));
    }
}
