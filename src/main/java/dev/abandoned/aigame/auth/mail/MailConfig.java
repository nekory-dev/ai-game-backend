package dev.abandoned.aigame.auth.mail;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableAsync;

/** 메일 발송 구현 선택 (SMTP 계정이 있으면 SMTP, 없으면 로그 출력) 및 비동기 실행 활성화. */
@Configuration
@EnableAsync
class MailConfig {

    /** [1] SMTP 발송기 등록 (spring.mail.username 에 Gmail 주소가 설정된 경우에만) */
    @Bean
    @ConditionalOnExpression("!'${spring.mail.username:}'.isBlank()")
    VerificationMailer smtpVerificationMailer(JavaMailSender sender, Environment env) {
        return new SmtpVerificationMailer(sender, env.getRequiredProperty("spring.mail.username"));
    }

    /** [2] 로그 출력 발송기 등록 (다른 VerificationMailer 가 없을 때의 대체 구현) */
    @Bean
    @ConditionalOnMissingBean(VerificationMailer.class)
    VerificationMailer loggingVerificationMailer() {
        return new LoggingVerificationMailer();
    }
}
