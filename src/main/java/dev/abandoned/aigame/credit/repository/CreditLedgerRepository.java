package dev.abandoned.aigame.credit.repository;

import dev.abandoned.aigame.credit.entity.CreditLedgerEntry;
import dev.abandoned.aigame.credit.entity.LedgerType;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CreditLedgerRepository extends JpaRepository<CreditLedgerEntry, Long> {

    /** [1] 같은 참조로 이미 반영된 원장 행 존재 여부 (멱등 판정) */
    boolean existsByTypeAndRefTypeAndRefId(LedgerType type, String refType, String refId);

    /** [2] 사용자의 원장 최신순 조회 */
    List<CreditLedgerEntry> findByUserIdOrderByIdDesc(long userId, Pageable page);

    /** [3] 사용자의 원장 합계 (계정 잔액 정합성 점검용) */
    @Query("select coalesce(sum(e.deltaCredits), 0) from CreditLedgerEntry e where e.userId = :userId")
    long sumByUserId(@Param("userId") long userId);
}
