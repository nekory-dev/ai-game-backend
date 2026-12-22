package dev.abandoned.aigame.payment.repository;

import dev.abandoned.aigame.payment.entity.PaymentRefund;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, Long> {

    /** [1] 주문의 환불 기록 */
    List<PaymentRefund> findByOrderIdOrderByIdAsc(String orderId);

    /** [2] 주문에서 환불 완료된 금액 합계 (원) */
    @Query("select coalesce(sum(r.amountKrw), 0) from PaymentRefund r where r.orderId = :orderId and r.status = 'DONE'")
    long refundedKrw(@Param("orderId") String orderId);

    /** [3] 주문에서 회수한 크레딧 합계 (환불 완료분) */
    @Query("select coalesce(sum(r.creditsClawed), 0) from PaymentRefund r where r.orderId = :orderId and r.status = 'DONE'")
    long clawedCredits(@Param("orderId") String orderId);
}
