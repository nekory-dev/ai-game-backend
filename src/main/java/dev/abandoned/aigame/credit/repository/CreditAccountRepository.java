package dev.abandoned.aigame.credit.repository;

import dev.abandoned.aigame.credit.entity.CreditAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CreditAccountRepository extends JpaRepository<CreditAccount, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(value = """
           SELECT a
           FROM CreditAccount a
           WHERE a.userId = :userId
           """)
    Optional<CreditAccount> lockByUserId(
            @Param("userId") long userId
    );

    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO credit_account (user_id, balance_credits, version, updated_at)
            VALUES (:userId, 0, 0, :now)
            ON DUPLICATE KEY UPDATE user_id = user_id
            """)
    int insertIfAbsent(
            @Param("userId") long userId,
            @Param("now") long now
    );
}