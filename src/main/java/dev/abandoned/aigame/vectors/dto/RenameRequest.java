package dev.abandoned.aigame.vectors.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 게임 id 변경 요청 (기존 id, 새 id 각 1~200자). */
public record RenameRequest(
        @NotNull(message = "Required") @Size(min = 1, max = 200, message = "Expected 1-200 characters") String oldGameId,
        @NotNull(message = "Required") @Size(min = 1, max = 200, message = "Expected 1-200 characters") String newGameId) {}
