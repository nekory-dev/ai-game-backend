package dev.abandoned.aigame.game.session.repository;

import dev.abandoned.aigame.game.session.entity.GameSession;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 게임 세션 리포지토리. */
public interface GameSessionRepository extends JpaRepository<GameSession, String> {

    /**
     * [1] 소유자 검증 포함 세션 조회
     *
     * <p>다른 사용자의 세션 id 는 조회되지 않는다.
     */
    Optional<GameSession> findByIdAndUserId(String id, long userId);

    /**
     * [2] 진행 중인 게임 목록 조회 (저장 슬롯 제외)
     *
     * @return 최근 플레이 순 (updatedAt 내림차순)
     */
    @org.springframework.data.jpa.repository.Query("select s from GameSession s where s.userId = :userId and s.slot is null order by s.updatedAt desc")
    List<GameSession> findWorking(@org.springframework.data.repository.query.Param("userId") long userId);

    /**
     * [3] 사용자의 특정 슬롯 세션 조회
     */
    Optional<GameSession> findByUserIdAndSlot(long userId, Integer slot);

    /**
     * [4] 사용자의 저장 슬롯 세션 전체 조회
     */
    List<GameSession> findByUserIdAndSlotIsNotNull(long userId);
}
