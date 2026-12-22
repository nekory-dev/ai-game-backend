package dev.abandoned.aigame.invite.mail;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;

/** 초대 코드 메일 발송 구현 선택. 인증 메일과 같은 규칙: SMTP 계정이 있으면 SMTP, 없으면 로그 출력. */
@Configuration
class InviteMailConfig {

    /** [1] SMTP 발송기 등록 (spring.mail.username 에 Gmail 주소가 설정된 경우에만) */
    @Bean
    @ConditionalOnExpression("!'${spring.mail.username:}'.isBlank()")
    InviteMailer smtpInviteMailer(JavaMailSender sender, Environment env) {
        return new SmtpInviteMailer(sender, env.getRequiredProperty("spring.mail.username"));
    }

    /** [2] 로그 출력 발송기 등록 (다른 InviteMailer 가 없을 때의 대체 구현) */
    @Bean
    @ConditionalOnMissingBean(InviteMailer.class)
    InviteMailer loggingInviteMailer() {
        return new LoggingInviteMailer();
    }
}
