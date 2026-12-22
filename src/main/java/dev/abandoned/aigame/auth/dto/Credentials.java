package dev.abandoned.aigame.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 로그인/가입 요청 본문. 이메일은 검증 전에 앞뒤 공백 제거 및 소문자 변환 (zod 의 .trim().toLowerCase().email().max(254) 와 동일). */
public record Credentials(
        @NotNull(message = "Required")
        @Size(max = 254, message = "Too big: expected string to have <=254 characters")
        @Pattern(regexp = EMAIL, message = "Invalid email address")
        String email,
        @NotNull(message = "Required")
        @Size(min = 8, max = 128, message = "Password must be 8-128 characters")
        String password) {

    // zod 의 .email() 과 같은 정규식
    public static final String EMAIL =
            "^(?!\\.)(?!.*\\.\\.)([A-Za-z0-9_'+\\-\\.]*)[A-Za-z0-9_+-]@([A-Za-z0-9][A-Za-z0-9\\-]*\\.)+[A-Za-z]{2,}$";

    /** [1] 이메일 정규화 (공백 제거, 소문자) */
    public Credentials {
        if (email != null) email = email.trim().toLowerCase();
    }
}
