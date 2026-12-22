package dev.abandoned.aigame.game.session.repository;

import dev.abandoned.aigame.game.session.entity.UserUnlock;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 계정 단위 해금 리포지토리. */
public interface UserUnlockRepository extends JpaRepository<UserUnlock, UserUnlock.Key> {

    /**
     * [1] 사용자의 해금 목록 전체 조회
     */
    List<UserUnlock> findByUserId(long userId);
}
