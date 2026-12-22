package dev.abandoned.aigame.vectors.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 유사도 검색 요청. limit, threshold 생략 시 컨트롤러 기본값 적용. */
public record SearchRequest(
        @NotNull(message = "Required") @Size(min = 1, max = 8192, message = "Expected 1-8192 numbers") List<@NotNull(message = "Required") Double> embedding,
        @NotNull(message = "Required") @Size(min = 1, max = 200, message = "Expected 1-200 characters") String gameId,
        Double limit,
        Double threshold,
        /** 선택적 상대 컷오프: 최고 점수보다 이 값 넘게 낮은 결과 제외. 생략 시 컷오프 없음. */
        @DecimalMin(value = "0", message = "Expected a number >= 0") Double margin) {}
