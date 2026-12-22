package dev.abandoned.aigame.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** POST /api/auth/signup-request 요청 본문. 이메일은 {@link Credentials} 와 같이 공백 제거 및 소문자 변환. */
public record SignupRequestBody(
        @NotNull(message = "Required")
        @Size(max = 254, message = "Too big: expected string to have <=254 characters")
        @Pattern(regexp = Credentials.EMAIL, message = "Invalid email address")
        String email,
        @Size(max = 200, message = "Too big: expected string to have <=200 characters")
        String note) {

    /** [1] 이메일 정규화 (공백 제거, 소문자) */
    public SignupRequestBody {
        if (email != null) email = email.trim().toLowerCase();
    }
}
