package dev.abandoned.aigame.vectors.dto;

import dev.abandoned.aigame.vectors.entity.VectorRecord;
import java.util.ArrayList;
import java.util.List;

/** 클라이언트용 저장 벡터 응답. 양자화 바이트를 정수 목록으로, 스케일과 함께 내려준다. */
public record VectorResponse(String id, String gameId, String role, String content, List<Integer> embedding, double scale, long timestamp) {

    /**
     * [1] 엔티티를 응답 DTO 로 변환 (바이트를 정수로 확장)
     */
    public static VectorResponse of(VectorRecord r) {
        List<Integer> emb = new ArrayList<>(r.getEmbedding().length);
        for (byte b : r.getEmbedding()) emb.add((int) b);
        return new VectorResponse(r.getId().getVectorId(), r.getId().getGameId(), r.getRole(), r.getContent(), emb, r.getScale(), r.getRecordedAt());
    }

    /** 목록 응답 래퍼: {"records": [...]}. */
    public record Listing(List<VectorResponse> records) {}
}
