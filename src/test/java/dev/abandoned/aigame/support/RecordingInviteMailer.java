package dev.abandoned.aigame.support;

import dev.abandoned.aigame.invite.mail.InviteMailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** 테스트용 초대 메일함: 보냈을 초대 코드를 메모리에 기록하고, 요청하면 다음 발송을 실패시킨다. e2e 서버에서는 비활성. */
@Component
@Primary
@ConditionalOnProperty(name = "e2e.logging-mailer", havingValue = "false", matchIfMissing = true)
public class RecordingInviteMailer implements InviteMailer {

    /** 발송 기록 1건 (수신자, 코드 원문, 만료 시각). */
    public record Mail(String to, String code, long expiresAtMs) {}

    private final List<Mail> sent = new CopyOnWriteArrayList<>();
    private final AtomicBoolean failNext = new AtomicBoolean();

    /** [1] 다음 발송 1회를 예외로 실패시키도록 예약 */
    public void failNext() { failNext.set(true); }

    /** [2] 발송 기록과 실패 예약 초기화 */
    public void reset() {
        sent.clear();
        failNext.set(false);
    }

    /** [3] 실패 예약이 있으면 예외, 아니면 기록에 추가 */
    @Override
    public void send(String toEmail, String code, long expiresAtMs) {
        if (failNext.getAndSet(false)) throw new IllegalStateException("smtp down");
        sent.add(new Mail(toEmail, code, expiresAtMs));
    }

    /** [4] 수신자 이메일로 필터링한 발송 기록 */
    public List<Mail> sentTo(String email) {
        return sent.stream().filter(m -> m.to().equals(email)).toList();
    }
}
