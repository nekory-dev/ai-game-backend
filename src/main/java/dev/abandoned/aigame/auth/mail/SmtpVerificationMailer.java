package dev.abandoned.aigame.auth.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;

/** 설정된 SMTP 서버로 메일 발송 (Gmail: smtp.gmail.com + 앱 비밀번호). */
public class SmtpVerificationMailer implements VerificationMailer {

    private static final Logger log = LoggerFactory.getLogger(SmtpVerificationMailer.class);

    private final JavaMailSender sender;
    private final String from;

    public SmtpVerificationMailer(JavaMailSender sender, String from) {
        this.sender = sender;
        this.from = from;
    }

    /**
     * [1] 인증 메일 발송 (제목과 본문은 한국어, 링크 유효 24시간 안내)
     *
     * 비동기 실행: SMTP 가 느리고 발송 실패가 가입 요청을 실패시키면 안 됨. 예외는 로그만 남기고 삼킴.
     */
    @Override
    @Async
    public void send(String toEmail, String verificationLink) {
        try {
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(toEmail);
            message.setSubject("[AI Game] 이메일 인증");
            message.setText("""
                    AI Game 가입을 완료하려면 아래 링크를 열어 이메일을 인증해 주세요.
                    (24시간 동안 유효합니다.)

                    %s

                    본인이 가입하지 않았다면 이 메일을 무시하셔도 됩니다.
                    """.formatted(verificationLink));
            sender.send(message);
            log.info("Verification mail sent to {}", toEmail);
        } catch (RuntimeException e) {
            log.error("Could not send the verification mail to {}: {}", toEmail, e.getMessage());
        }
    }
}
