package dev.abandoned.aigame.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** POST /api/auth/register 요청 본문. {@link Credentials} 에 초대 코드(선택)와 동의한 약관 버전을 더한 형태. 이메일은 공백 제거 및 소문자 변환. */
public record RegisterRequest(
        @NotNull(message = "Required")
        @Size(max = 254, message = "Too big: expected string to have <=254 characters")
        @Pattern(regexp = Credentials.EMAIL, message = "Invalid email address")
        String email,
        @NotNull(message = "Required")
        @Size(min = 8, max = 128, message = "Password must be 8-128 characters")
        String password,
        @Size(max = 64, message = "Too big: expected string to have <=64 characters")
        String inviteCode,
        @Size(max = 32, message = "Too big: expected string to have <=32 characters")
        String termsVersion) {

    /** [1] 이메일 정규화 (공백 제거, 소문자) */
    public RegisterRequest {
        if (email != null) email = email.trim().toLowerCase();
    }
}
