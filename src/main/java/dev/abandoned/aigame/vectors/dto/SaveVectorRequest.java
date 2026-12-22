package dev.abandoned.aigame.vectors.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 벡터 저장 요청. role 은 user, model, turn 중 하나, 임베딩은 1~8192개 숫자. */
public record SaveVectorRequest(
        @NotNull(message = "Required") @Size(min = 1, max = 200, message = "Expected 1-200 characters") String id,
        @NotNull(message = "Required") @Size(min = 1, max = 200, message = "Expected 1-200 characters") String gameId,
        @NotNull(message = "Required") @Pattern(regexp = "user|model|turn", message = "Invalid option: expected one of \"user\"|\"model\"|\"turn\"") String role,
        @NotNull(message = "Required") @Size(max = 200_000, message = "Too big: expected <=200000 characters") String content,
        @NotNull(message = "Required") @Size(min = 1, max = 8192, message = "Expected 1-8192 numbers") List<@NotNull(message = "Required") Double> embedding,
        @NotNull(message = "Required") Double timestamp) {}
