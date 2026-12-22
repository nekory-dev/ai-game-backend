package dev.abandoned.aigame.auth.mail;

/** 인증 링크 발송 계약. 가입 메일이 외부로 나가는 유일한 경계. */
public interface VerificationMailer {

    /**
     * [1] 인증 링크 발송
     *
     * 예외를 던지지 말 것: 발송 실패는 로그로 남기고, 사용자가 재발송을 요청할 수 있음.
     */
    void send(String toEmail, String verificationLink);
}
