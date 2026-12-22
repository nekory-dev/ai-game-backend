package dev.abandoned.aigame.payment.repository;

import dev.abandoned.aigame.payment.entity.OrderStatus;
import dev.abandoned.aigame.payment.entity.PaymentOrder;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    /** [1] 주문 번호로 조회 */
    Optional<PaymentOrder> findByOrderId(String orderId);

    /** [2] 사용자의 주문 최신순 조회 */
    List<PaymentOrder> findByUserIdOrderByIdDesc(long userId, Pageable page);

    /** [3] 상태별 주문 최신순 조회 (관리자) */
    List<PaymentOrder> findByStatusOrderByIdDesc(OrderStatus status, Pageable page);

    /** [4] 전체 주문 최신순 조회 (관리자) */
    List<PaymentOrder> findAllByOrderByIdDesc(Pageable page);

    /** [5] 결제사별 승인된 적 있는 주문 수 (환불된 주문 포함, 시험 결제 횟수 상한 판정) */
    long countByProviderAndStatusIn(String provider, Collection<OrderStatus> statuses);

    /** [6] 결제사별 승인된 적 있는 주문의 결제 금액 합계 (원) */
    @Query("select coalesce(sum(o.amountKrw), 0) from PaymentOrder o where o.provider = :provider and o.status in :statuses")
    long sumAmountKrw(@Param("provider") String provider, @Param("statuses") Collection<OrderStatus> statuses);

    /** [7] 사용자의 기간 내 미결제 주문 수 (주문 남발 방지) */
    long countByUserIdAndStatusAndCreatedAtAfter(long userId, OrderStatus status, long createdAt);

    /** [8] 오래된 미결제 주문 (만료 처리 대상) */
    List<PaymentOrder> findByStatusAndCreatedAtBefore(OrderStatus status, long createdAt);
}
