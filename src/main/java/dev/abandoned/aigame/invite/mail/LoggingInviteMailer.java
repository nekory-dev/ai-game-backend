package dev.abandoned.aigame.invite.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SMTP 계정이 없을 때의 개발용 대체 구현. 코드를 메일 대신 로그로 출력 (운영 prod 프로필은 SMTP 계정 없이는 기동하지 않음). */
public class LoggingInviteMailer implements InviteMailer {

    private static final Logger log = LoggerFactory.getLogger(LoggingInviteMailer.class);

    /** [1] 초대 코드를 경고 로그로 출력 (메일 미발송) */
    @Override
    public void send(String toEmail, String code, long expiresAtMs) {
        log.warn("MAIL_USERNAME is not set, so no mail is sent. Invite code for {}: {}", toEmail, code);
    }
}
