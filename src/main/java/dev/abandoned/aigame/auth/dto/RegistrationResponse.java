package dev.abandoned.aigame.auth.dto;

/** 가입 결과. 계정은 생성됐지만 메일 링크로 인증하기 전에는 로그인 불가 (세션 쿠키 미발급). */
public record RegistrationResponse(UserResponse.User user, boolean verificationRequired) {

    /** [1] 사용자 응답을 가입 응답으로 변환 (verificationRequired 는 항상 true) */
    public static RegistrationResponse of(UserResponse res) {
        return new RegistrationResponse(res.user(), true);
    }
}
