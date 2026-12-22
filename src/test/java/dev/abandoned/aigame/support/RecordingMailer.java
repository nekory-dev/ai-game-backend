package dev.abandoned.aigame.support;

import dev.abandoned.aigame.auth.mail.VerificationMailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** 테스트용 메일함: 애플리케이션이 보냈을 인증 링크를 메모리에 기록. e2e 서버에서는 비활성(링크는 로그로 출력). */
@Component
@Primary
@ConditionalOnProperty(name = "e2e.logging-mailer", havingValue = "false", matchIfMissing = true)
public class RecordingMailer implements VerificationMailer {

    /** 발송 기록 1건 (수신자, 인증 링크). */
    public record Mail(String to, String link) {
        /** [1] 링크의 token= 뒤 값 추출 */
        public String token() {
            return link.substring(link.indexOf("token=") + "token=".length());
        }
    }

    private final List<Mail> sent = new CopyOnWriteArrayList<>();

    /** [2] 발송 대신 기록에 추가 */
    @Override
    public void send(String toEmail, String verificationLink) {
        sent.add(new Mail(toEmail, verificationLink));
    }

    /** [3] 수신자 이메일로 필터링한 발송 기록 목록 */
    public List<Mail> sentTo(String email) {
        return sent.stream().filter(m -> m.to().equals(email)).toList();
    }

    /** [4] 수신자의 가장 최근 발송 기록 (없으면 예외) */
    public Mail last(String email) {
        List<Mail> mails = sentTo(email);
        return mails.get(mails.size() - 1);
    }
}
