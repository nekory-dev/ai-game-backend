package dev.abandoned.aigame.payment.job;

import dev.abandoned.aigame.payment.service.PaymentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 10분마다 오래된 미결제 주문을 정리한다 (결제가 승인됐는데 지급이 끊긴 주문은 복구). 인스턴스가 하나라는 전제. */
@Component
public class PaymentReconcileJob {
    private static final Logger log = LoggerFactory.getLogger(PaymentReconcileJob.class);

    private final PaymentService payments;

    public PaymentReconcileJob(PaymentService payments) {
        this.payments = payments;
    }

    /** [1] 오래된 미결제 주문 정리 */
    @Scheduled(fixedDelay = 600_000, initialDelay = 120_000)
    void reconcile() {
        try {
            int handled = payments.reconcileStaleOrders();
            if (handled > 0) log.info("미결제 주문 {}건 정리", handled);
        } catch (RuntimeException e) {
            log.warn("결제 대사 실패", e);
        }
    }
}
