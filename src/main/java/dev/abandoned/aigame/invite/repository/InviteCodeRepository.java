package dev.abandoned.aigame.invite.repository;

import dev.abandoned.aigame.invite.entity.InviteCode;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 초대 코드 리포지토리. */
public interface InviteCodeRepository extends JpaRepository<InviteCode, Long> {

    /** [1] 코드 해시로 조회 */
    Optional<InviteCode> findByCodeHash(String codeHash);

    /** [2] 최신 발급순 전체 목록 */
    List<InviteCode> findAllByOrderByIdDesc();

    /**
     * [3] 코드 1회 사용을 조건부 UPDATE 한 번으로 원자적으로 소진
     *
     * 사용 가능 조건(폐기 안 됨, 남은 횟수, 만료 전, 이메일 일치)을 WHERE 에 넣어 동시 사용 경쟁에서도 횟수를 넘기지 않는다.
     *
     * @param now 현재 시각 (epoch ms)
     * @param email 가입하려는 이메일 (코드에 이메일이 지정된 경우에만 비교)
     * @return 소진되었으면 1, 사용할 수 없으면 0
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update InviteCode c set c.usedCount = c.usedCount + 1 where c.codeHash = :hash and c.revoked = false "
            + "and c.usedCount < c.maxUses and (c.expiresAt is null or c.expiresAt > :now) and (c.email is null or c.email = :email)")
    int consume(@Param("hash") String hash, @Param("now") long now, @Param("email") String email);
}
