package dev.abandoned.aigame.vectors.repository;

import dev.abandoned.aigame.vectors.entity.VectorRecord;
import dev.abandoned.aigame.vectors.entity.VectorRecordId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 장기 기억(vectors) 리포지토리. */
public interface VectorRepository extends JpaRepository<VectorRecord, VectorRecordId> {

    /**
     * [1] 사용자의 전체 벡터 조회
     */
    List<VectorRecord> findByIdUserId(long userId);

    /**
     * [2] 사용자의 특정 게임 벡터 조회
     */
    List<VectorRecord> findByIdUserIdAndIdGameId(long userId, String gameId);

    /**
     * [3] 사용자의 전체 벡터 최신순 조회
     */
    List<VectorRecord> findByIdUserIdOrderByRecordedAtDesc(long userId);

    /**
     * [4] 사용자의 특정 게임 벡터 최신순 조회
     */
    List<VectorRecord> findByIdUserIdAndIdGameIdOrderByRecordedAtDesc(long userId, String gameId);

    /**
     * [5] 벡터 원자적 삽입 또는 갱신 (키 충돌 시 덮어쓰기)
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO vectors (user_id, game_id, id, role, content, embedding, scale, `timestamp`)
            VALUES (:userId, :gameId, :id, :role, :content, :embedding, :scale, :timestamp) AS new_row
            ON DUPLICATE KEY UPDATE role = new_row.role, content = new_row.content,
              embedding = new_row.embedding, scale = new_row.scale, `timestamp` = new_row.`timestamp`""")
    void upsert(@Param("userId") long userId, @Param("gameId") String gameId, @Param("id") String id,
                @Param("role") String role, @Param("content") String content, @Param("embedding") byte[] embedding,
                @Param("scale") double scale, @Param("timestamp") long timestamp);

    /**
     * [6] 벡터 단건 삭제
     */
    @Modifying
    @Query("delete from VectorRecord v where v.id.userId = :userId and v.id.gameId = :gameId and v.id.vectorId = :id")
    void deleteOne(@Param("userId") long userId, @Param("gameId") String gameId, @Param("id") String id);

    /**
     * [7] 게임의 벡터 전체 삭제
     */
    @Modifying
    @Query("delete from VectorRecord v where v.id.userId = :userId and v.id.gameId = :gameId")
    void deleteGame(@Param("userId") long userId, @Param("gameId") String gameId);

    /**
     * [8] 사용자의 벡터 전체 삭제
     */
    @Modifying
    @Query("delete from VectorRecord v where v.id.userId = :userId")
    void deleteAllOf(@Param("userId") long userId);

    /**
     * [9] 게임 id 변경 1단계: 대상 게임에 같은 id 로 이미 있는 행 삭제
     *
     * <p>이후 moveGame 이 이동하면 기존 행은 이동 쪽으로 교체된다.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            DELETE target FROM vectors target
            JOIN vectors source ON source.user_id = target.user_id AND source.id = target.id AND source.game_id = :oldGameId
            WHERE target.user_id = :userId AND target.game_id = :newGameId""")
    void deleteCollisions(@Param("userId") long userId, @Param("oldGameId") String oldGameId, @Param("newGameId") String newGameId);

    /**
     * [10] 게임 id 변경 2단계: 벡터를 새 게임 id 로 이동
     */
    @Modifying
    @Query(nativeQuery = true, value = "UPDATE vectors SET game_id = :newGameId WHERE user_id = :userId AND game_id = :oldGameId")
    void moveGame(@Param("userId") long userId, @Param("oldGameId") String oldGameId, @Param("newGameId") String newGameId);

    /**
     * [11] 게임의 장기 기억 복사 (저장 슬롯 저장 또는 슬롯에서 불러온 게임용)
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO vectors (user_id, game_id, id, role, content, embedding, scale, `timestamp`)
            SELECT user_id, :newGameId, id, role, content, embedding, scale, `timestamp` FROM vectors
            WHERE user_id = :userId AND game_id = :oldGameId""")
    void copyGame(@Param("userId") long userId, @Param("oldGameId") String oldGameId, @Param("newGameId") String newGameId);

    /**
     * [12] 기준 시각 이후 벡터 삭제 (되돌리기 시 해당 기억 폐기)
     */
    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM vectors WHERE user_id = :userId AND game_id = :gameId AND `timestamp` > :after")
    void deleteAfter(@Param("userId") long userId, @Param("gameId") String gameId, @Param("after") long after);

    /**
     * [13] 존재하지 않는 게임(해당 id 의 game_session 없음)의 벡터 중 기준 시각보다 오래된 것 삭제
     *
     * @return 삭제 건수
     */
    @Modifying
    @Query(nativeQuery = true, value = "DELETE v FROM vectors v LEFT JOIN game_session s ON s.id = v.game_id WHERE s.id IS NULL AND v.`timestamp` < :before")
    int purgeOrphans(@Param("before") long before);

    /**
     * [14] 현재 게임을 제외한 임시 게임(game_id 가 temp_ 로 시작) 벡터 삭제
     *
     * @param keep 보존할 현재 임시 게임 id
     */
    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM vectors WHERE user_id = :userId AND game_id LIKE 'temp\\_%' AND game_id <> :keep")
    void purgeTemp(@Param("userId") long userId, @Param("keep") String keep);
}
