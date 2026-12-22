package dev.abandoned.aigame.saves.dto;

import dev.abandoned.aigame.saves.entity.Save;
import java.util.List;

/** 저장 슬롯 응답: 슬롯 번호, 저장 JSON 문자열, 갱신 시각 (epoch ms). */
public record SaveResponse(int slot, String data, long updatedAt) {

    /** [1] 엔티티를 응답으로 변환 */
    public static SaveResponse of(Save s) {
        return new SaveResponse(s.getId().getSlot(), s.getData(), s.getUpdatedAt());
    }

    /** 목록 응답 {"saves": [...]} */
    public record Listing(List<SaveResponse> saves) {}
}
