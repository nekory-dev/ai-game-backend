package dev.abandoned.aigame.auth.repository;

import dev.abandoned.aigame.auth.entity.UserSession;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 로그인 세션 저장소. 변경 쿼리는 호출하는 서비스의 트랜잭션 안에서 실행한다. */
public interface UserSessionRepository extends JpaRepository<UserSession, String> {

    /** [1] 토큰 해시로 세션과 계정(role, 비활성 여부) 조회 */
    @Query("select new dev.abandoned.aigame.auth.repository.SessionLookup(s.userId, u.role, u.disabled, s.createdAt, s.lastSeenAt, s.expiresAt) "
            + "from UserSession s, User u where u.id = s.userId and s.tokenHash = :hash")
    Optional<SessionLookup> lookup(@Param("hash") String hash);

    /** [2] 마지막 사용 시각 갱신 */
    @Modifying
    @Query("update UserSession s set s.lastSeenAt = :now where s.tokenHash = :hash")
    int touch(@Param("hash") String hash, @Param("now") long now);

    /** [3] 세션 1건 삭제 */
    @Modifying
    @Query("delete from UserSession s where s.tokenHash = :hash")
    int deleteOne(@Param("hash") String hash);

    /** [4] 사용자의 세션 전체 삭제 */
    @Modifying
    @Query("delete from UserSession s where s.userId = :userId")
    int deleteAllOf(@Param("userId") long userId);

    /** [5] 지정한 세션을 뺀 사용자의 세션 삭제 */
    @Modifying
    @Query("delete from UserSession s where s.userId = :userId and s.tokenHash <> :hash")
    int deleteAllExcept(@Param("userId") long userId, @Param("hash") String hash);

    /** [6] 절대 만료가 지난 세션 삭제 */
    @Modifying
    @Query("delete from UserSession s where s.expiresAt <= :now")
    int deleteExpired(@Param("now") long now);

    /** [7] 사용자의 세션 해시 (오래된 순, 상한 초과분 정리용) */
    @Query("select s.tokenHash from UserSession s where s.userId = :userId order by s.createdAt asc, s.tokenHash asc")
    List<String> hashesOldestFirst(@Param("userId") long userId);
}
