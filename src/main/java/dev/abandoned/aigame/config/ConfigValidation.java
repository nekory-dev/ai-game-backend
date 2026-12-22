package dev.abandoned.aigame.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import jakarta.annotation.PostConstruct;

/** AppProperties 등록 및 prod 프로파일 필수 설정 검증. */
@Configuration
@EnableConfigurationProperties(AppProperties.class)
public class ConfigValidation {

    /** prod 프로파일 기동 시 필수 설정 검사. 누락되면 기동 중단. */
    @Configuration
    @Profile("prod")
    static class ProdChecks {
        private final AppProperties props;

        private final String mailUsername;

        ProdChecks(AppProperties props, @Value("${spring.mail.username:}") String mailUsername) {
            this.props = props;
            this.mailUsername = mailUsername;
        }

        /**
         * [1] prod 필수 설정 검증
         *
         * JWT 비밀키 32자 미만이면 기동 실패. 메일 계정 미설정이어도 기동 실패 (가입 시 인증 메일 발송).
         *
         * @throws IllegalStateException 필수 설정 누락 시 발생
         */
        @PostConstruct
        void check() {
            if (props.getJwtSecret() == null || props.getJwtSecret().length() < 32) {
                throw new IllegalStateException("JWT_SECRET (>= 32 chars) is required in production.");
            }
            if (!props.getAdmin().getHost().isBlank() && props.getAdmin().getJwtSecret().length() < 32) {
                throw new IllegalStateException("APP_ADMIN_JWT_SECRET (>= 32 chars) is required when APP_ADMIN_HOST is set.");
            }
            if (props.getPayment().isEnabled() && "fake".equalsIgnoreCase(props.getPayment().getProvider())) {
                throw new IllegalStateException("APP_PAYMENT_PROVIDER=fake cannot be used with payments enabled in production.");
            }
            if (props.getUserKey().isEnabled() && !dev.abandoned.aigame.userkey.ApiKeyVault.isValidMasterKey(props.getUserKey().getEncryptionKey())) {
                throw new IllegalStateException("USER_KEY_ENCRYPTION_KEY (base64 of 32 bytes) is required when APP_USER_KEY_ENABLED is true.");
            }
            if (mailUsername == null || mailUsername.isBlank()) {
                throw new IllegalStateException("MAIL_USERNAME (the Gmail address) is required in production: sign-up sends a verification mail.");
            }
        }
    }
}
