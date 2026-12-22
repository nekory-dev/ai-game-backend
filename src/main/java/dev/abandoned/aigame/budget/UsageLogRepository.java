package dev.abandoned.aigame.budget;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 사용량 기록 리포지토리. 합계는 모두 추정 비용(마이크로 USD) 기준. */
public interface UsageLogRepository extends JpaRepository<UsageLog, Long> {

    /**
     * [1] 사용자 1명의 기간 내 서비스 키 비용 합계 조회 (이용자 키 호출 제외)
     *
     * @param from 기간 시작 (epoch ms, 포함)
     * @return 마이크로 USD 합계 (기록이 없으면 0)
     */
    @Query("select coalesce(sum(l.costMicroUsd), 0) from UsageLog l where l.userId = :userId and l.createdAt >= :from and l.keySource = 'SERVER'")
    long sumOfUser(@Param("userId") long userId, @Param("from") long from);

    /**
     * [2] 서비스 전체의 기간 내 서비스 키 비용 합계 조회 (role=admin 계정 사용분, 이용자 키 호출 제외)
     *
     * @param from 기간 시작 (epoch ms, 포함)
     * @return 마이크로 USD 합계 (기록이 없으면 0)
     */
    @Query("select coalesce(sum(l.costMicroUsd), 0) from UsageLog l where l.createdAt >= :from and l.keySource = 'SERVER' "
            + "and l.userId not in (select u.id from User u where lower(u.role) = 'admin')")
    long sumOfPlayers(@Param("from") long from);
}
