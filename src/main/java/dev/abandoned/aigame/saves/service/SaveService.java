package dev.abandoned.aigame.saves.service;

import dev.abandoned.aigame.saves.dto.SaveResponse;
import dev.abandoned.aigame.saves.repository.SaveRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 계정별 저장 슬롯. 슬롯 -1 은 자동 저장. 쓰기는 저장소의 원자적 upsert 에 위임. */
@Service
public class SaveService {

    private final SaveRepository saves;

    public SaveService(SaveRepository saves) {
        this.saves = saves;
    }

    /** [1] 사용자의 저장 슬롯 목록 조회 (읽기 전용 트랜잭션) */
    @Transactional(readOnly = true)
    public List<SaveResponse> list(long userId) {
        return saves.findByIdUserId(userId).stream().map(SaveResponse::of).toList();
    }

    /**
     * [2] 슬롯 저장 (없으면 생성, 있으면 덮어쓰기). 갱신 시각 = 현재 시각
     *
     * @param data 클라이언트의 SaveData JSON (요청 DTO 에서 검증 완료), 가공 없이 그대로 저장
     */
    @Transactional
    public void put(long userId, int slot, String data) {
        saves.upsert(userId, slot, data, System.currentTimeMillis());
    }

    /** [3] 슬롯 삭제 */
    @Transactional
    public void delete(long userId, int slot) {
        saves.deleteSlot(userId, slot);
    }
}
