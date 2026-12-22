package dev.abandoned.aigame.invite.mail;

import java.time.Instant;
import java.time.ZoneId;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** 설정된 SMTP 서버로 초대 코드 메일을 동기 발송 (Gmail: smtp.gmail.com + 앱 비밀번호). 실패는 예외로 전달. */
public class SmtpInviteMailer implements InviteMailer {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final JavaMailSender sender;
    private final String from;

    public SmtpInviteMailer(JavaMailSender sender, String from) {
        this.sender = sender;
        this.from = from;
    }

    /**
     * [1] 초대 코드 메일 발송 (제목과 본문은 한국어, 만료일은 한국 시간 날짜)
     *
     * @throws org.springframework.mail.MailException SMTP 발송 실패 시 발생
     */
    @Override
    public void send(String toEmail, String code, long expiresAtMs) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(toEmail);
        message.setSubject("[AI Game] 초대 코드");
        message.setText("""
                가입 신청이 승인되었습니다. 아래 코드를 가입 화면에 입력해 주세요.
                (코드는 %s 까지, 신청한 이메일로만 사용할 수 있습니다.)

                %s
                """.formatted(Instant.ofEpochMilli(expiresAtMs).atZone(KST).toLocalDate(), code));
        sender.send(message);
    }
}
