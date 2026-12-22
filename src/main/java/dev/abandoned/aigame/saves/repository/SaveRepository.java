package dev.abandoned.aigame.saves.repository;

import dev.abandoned.aigame.saves.entity.Save;
import dev.abandoned.aigame.saves.entity.SaveId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 저장 슬롯 저장소. */
public interface SaveRepository extends JpaRepository<Save, SaveId> {

    /** [1] 사용자의 전체 슬롯 조회 */
    List<Save> findByIdUserId(long userId);

    /** [2] 슬롯 원자적 upsert (같은 슬롯 동시 쓰기에도 안전, 기존 데이터를 읽어오지 않음) */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO saves (user_id, slot, data, updated_at) VALUES (:userId, :slot, :data, :updatedAt) AS new_row
            ON DUPLICATE KEY UPDATE data = new_row.data, updated_at = new_row.updated_at""")
    void upsert(@Param("userId") long userId, @Param("slot") int slot, @Param("data") String data,
                @Param("updatedAt") long updatedAt);

    /** [3] 사용자의 슬롯 삭제 */
    @Modifying
    @Query("delete from Save s where s.id.userId = :userId and s.id.slot = :slot")
    void deleteSlot(@Param("userId") long userId, @Param("slot") int slot);
}
