package dev.abandoned.aigame.game.session.repository;

import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameMessageId;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 채팅 메시지 리포지토리. */
public interface GameMessageRepository extends JpaRepository<GameMessage, GameMessageId> {

    /**
     * [1] 세션의 전체 메시지 조회
     *
     * @return 순번 오름차순 목록
     */
    @Query("select m from GameMessage m where m.id.sessionId = :sessionId order by m.id.seq")
    List<GameMessage> findAllOf(@Param("sessionId") String sessionId);

    /**
     * [1-1] 지정 순번 이하의 마지막 정상 메시지 본문 조회 (슬롯 미리보기용, 본문 외 칸은 읽지 않음)
     *
     * @return 순번 내림차순 첫 건만 담은 목록, 해당 메시지가 없으면 빈 목록
     */
    @Query("select m.content from GameMessage m where m.id.sessionId = :sessionId and m.id.seq <= :lastSeq and m.isError = false order by m.id.seq desc limit 1")
    List<String> lastCleanContent(@Param("sessionId") String sessionId, @Param("lastSeq") int lastSeq);

    /**
     * [2] 세션의 최근 메시지 n 개 조회
     *
     * @return 순번 내림차순 목록
     */
    @Query("select m from GameMessage m where m.id.sessionId = :sessionId order by m.id.seq desc limit :n")
    List<GameMessage> findLast(@Param("sessionId") String sessionId, @Param("n") int n);

    /**
     * [3] 지정 순번 이후 메시지 삭제 (되감기용)
     *
     * @param seq 이 순번까지는 유지
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("delete from GameMessage m where m.id.sessionId = :sessionId and m.id.seq > :seq")
    void deleteAfter(@Param("sessionId") String sessionId, @Param("seq") int seq);

    /**
     * [4] 세션의 최대 메시지 순번 조회
     *
     * @return 메시지가 없으면 빈 Optional
     */
    @Query("select max(m.id.seq) from GameMessage m where m.id.sessionId = :sessionId")
    Optional<Integer> maxSeq(@Param("sessionId") String sessionId);

    /**
     * [5] 세션의 메시지 전체를 다른 세션으로 복사 (슬롯 저장, 불러오기용)
     *
     * 열 목록은 game_message 테이블 정의(V3, V5)와 같아야 한다. 열을 추가하면 이 문장도 함께 고칠 것 (GameSlotsApiTest 가 열 수를 검증).
     *
     * @return 복사된 행 수
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO game_message (session_id, seq, role, content, thinking, status_thinking, status, usage_info, gate_json, is_error, created_at)
            SELECT :newSessionId, seq, role, content, thinking, status_thinking, status, usage_info, gate_json, is_error, created_at
            FROM game_message WHERE session_id = :oldSessionId""")
    int copyAll(@Param("oldSessionId") String oldSessionId, @Param("newSessionId") String newSessionId);
}
