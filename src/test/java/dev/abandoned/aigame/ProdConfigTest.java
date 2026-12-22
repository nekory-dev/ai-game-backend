package dev.abandoned.aigame;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import dev.abandoned.aigame.config.ConfigValidation;

/** prod 프로필의 ConfigValidation 기동 검증: JWT 비밀키와 메일 계정이 없으면 기동 실패. */
class ProdConfigTest {

    /**
     * [1] prod 프로필 + ConfigValidation 만 올리는 컨텍스트 러너 생성
     *
     * @param props 추가 프로퍼티(key=value)
     */
    private ApplicationContextRunner runner(String... props) {
        return new ApplicationContextRunner()
                .withUserConfiguration(ConfigValidation.class)
                .withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues(props);
    }

    /** [2] JWT 비밀키 없음 또는 32자 미만이면 기동 실패, 32자 이상이면 통과 */
    @Test
    void prodRefusesMissingOrShortJwtSecret() {
        runner().run(ctx -> assertThat(ctx).hasFailed());
        runner("app.jwt-secret=short").run(ctx -> assertThat(ctx).hasFailed());
        runner("app.jwt-secret=" + "x".repeat(32), "spring.mail.username=me@example.com").run(ctx -> assertThat(ctx).hasNotFailed());
    }

    /** [3] 비밀키가 유효해도 메일 계정(spring.mail.username)이 없으면 기동 실패 */
    @Test
    void prodRefusesToStartWithoutAMailAccount() {
        runner("app.jwt-secret=" + "x".repeat(32)).run(ctx -> assertThat(ctx).hasFailed());
    }
}
