package dev.abandoned.aigame.profile.repository;

import dev.abandoned.aigame.profile.entity.UserProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {

    /** [1] (닉네임, 식별 번호) 조합이 이미 쓰이는지 */
    boolean existsByNicknameAndTag(String nickname, String tag);

    /**
     * [2] 프로필 생성 (이미 있거나 (닉네임, 번호) 가 겹치면 0행). 유니크 위반 예외로 트랜잭션이 깨지지 않게 INSERT IGNORE 를 쓴다.
     *
     * @return 생성된 행 수
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT IGNORE INTO user_profile (user_id, nickname, tag, created_at, updated_at)
            VALUES (:userId, :nickname, :tag, :now, :now)
            """)
    int insertIfFree(@Param("userId") long userId, @Param("nickname") String nickname, @Param("tag") String tag, @Param("now") long now);
}
