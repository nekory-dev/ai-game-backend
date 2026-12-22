package dev.abandoned.aigame.auth.mail;

import dev.abandoned.aigame.config.AppProperties;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** VerificationRequested 이벤트를 받아 인증 링크를 만들고 메일 발송기에 전달. */
@Component
class VerificationMailListener {

    private static final Logger log = LoggerFactory.getLogger(VerificationMailListener.class);

    private final VerificationMailer mailer;
    private final String publicUrl;

    /** 공개 주소 끝의 슬래시는 제거해 저장 (링크 이중 슬래시 방지). */
    VerificationMailListener(VerificationMailer mailer, AppProperties props) {
        this.mailer = mailer;
        this.publicUrl = props.getPublicUrl().replaceAll("/+$", "");
    }

    /**
     * [1] 인증 링크 메일 발송 요청
     *
     * 커밋 이후에 실행 (롤백된 가입이 존재하지 않는 계정에 메일을 보내지 않도록). 링크는 공개 주소의
     * /api/auth/verify-email?token=... 형태. 발송기 호출 실패는 로그만 남기고 삼킴.
     */
    @TransactionalEventListener
    void on(VerificationRequested event) {
        String link = publicUrl + "/api/auth/verify-email?token=" + URLEncoder.encode(event.token(), StandardCharsets.UTF_8);
        try {
            mailer.send(event.email(), link);
        } catch (RuntimeException e) {
            log.error("Could not hand the verification mail for {} to the mailer: {}", event.email(), e.getMessage());
        }
    }
}
