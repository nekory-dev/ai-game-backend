package dev.abandoned.aigame.auth.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SMTP 계정이 없을 때의 개발용 대체 구현. 링크를 메일함 대신 로그로 출력. */
public class LoggingVerificationMailer implements VerificationMailer {

    private static final Logger log = LoggerFactory.getLogger(LoggingVerificationMailer.class);

    /** [1] 인증 링크를 경고 로그로 출력 (메일 미발송) */
    @Override
    public void send(String toEmail, String verificationLink) {
        log.warn("MAIL_USERNAME is not set, so no mail is sent. Verification link for {}: {}", toEmail, verificationLink);
    }
}
