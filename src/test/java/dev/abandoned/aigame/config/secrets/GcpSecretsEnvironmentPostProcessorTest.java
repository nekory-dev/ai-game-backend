package dev.abandoned.aigame.config.secrets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.mock.env.MockEnvironment;

/** GCP Secret Manager 값을 환경에 주입하는 후처리기 검증: 대상 시크릿, 우선순위, 누락 시 기동 실패, Boot 등록. */
class GcpSecretsEnvironmentPostProcessorTest {

    private final Map<String, String> secrets = new HashMap<>();
    private String seenProject, seenVersion, seenCredentialsFile;
    private final List<String> reads = new java.util.ArrayList<>();

    /** [1] 가짜 시크릿 저장소를 쓰는 후처리기 생성 (전달받은 설정과 읽은 시크릿 ID 기록) */
    private GcpSecretsEnvironmentPostProcessor processor() {
        return new GcpSecretsEnvironmentPostProcessor(cfg -> {
            seenProject = cfg.getProjectId();
            seenVersion = cfg.getVersion();
            seenCredentialsFile = cfg.getCredentialsFile();
            return id -> { reads.add(id); return Optional.ofNullable(secrets.get(id)); };
        });
    }

    /** [2] provider=gcp, project-id=my-project 가 설정된 환경 생성 */
    private MockEnvironment gcpEnv() {
        return new MockEnvironment().withProperty("app.secrets.provider", "gcp").withProperty("app.secrets.project-id", "my-project");
    }

    /** [3] provider 가 env 이면 아무것도 읽거나 등록하지 않음 */
    @Test
    void doesNothingForTheEnvProvider() {
        var env = new MockEnvironment();
        processor().postProcessEnvironment(env, null);
        assertThat(reads).isEmpty();
        assertThat(env.getPropertySources().contains(GcpSecretsEnvironmentPostProcessor.SOURCE_NAME)).isFalse();
    }

    /** [4] JWT 비밀키와 DB 비밀번호를 최우선 순위로 주입 (환경변수 값 덮어씀) */
    @Test
    void loadsJwtSecretAndDatabasePasswordWithTopPrecedence() {
        secrets.put("jwt-secret", "j".repeat(40));
        secrets.put("database-password", "db-pass");
        var env = gcpEnv().withProperty("spring.datasource.password", "from-env-var");
        processor().postProcessEnvironment(env, null);

        assertThat(seenProject).isEqualTo("my-project");
        assertThat(seenVersion).isEqualTo("latest");
        assertThat(env.getProperty("app.jwt-secret")).isEqualTo("j".repeat(40));
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("db-pass");
        assertThat(reads).containsExactly("jwt-secret", "database-password"); // Gemini 키는 여기서 읽지 않음
    }

    /** [5] 메일 비밀번호는 시크릿 ID 가 설정된 경우에만 읽음 */
    @Test
    void mailPasswordIsReadOnlyWhenItsSecretIdIsConfigured() {
        secrets.put("jwt-secret", "j".repeat(40));
        secrets.put("database-password", "db-pass");
        secrets.put("gmail-app-password", "app-pass");
        var env = gcpEnv().withProperty("app.secrets.mail-password-id", "gmail-app-password");
        processor().postProcessEnvironment(env, null);
        assertThat(env.getProperty("spring.mail.password")).isEqualTo("app-pass");
        assertThat(reads).containsExactly("jwt-secret", "database-password", "gmail-app-password");
    }

    /** [5-1] 관리자 세션 비밀은 시크릿 ID 가 설정된 경우에만 읽고 app.admin.jwt-secret 에 최우선으로 주입 (기본은 읽지 않음) */
    @Test
    void theAdminSessionSecretIsReadOnlyWhenItsSecretIdIsConfigured() {
        secrets.put("jwt-secret", "j".repeat(40));
        secrets.put("database-password", "db-pass");
        secrets.put("admin-jwt-secret", "a".repeat(48));

        var off = gcpEnv().withProperty("app.admin.jwt-secret", "from-env-var");
        processor().postProcessEnvironment(off, null);
        assertThat(reads).containsExactly("jwt-secret", "database-password");
        assertThat(off.getProperty("app.admin.jwt-secret")).isEqualTo("from-env-var");

        reads.clear();
        var on = gcpEnv().withProperty("app.secrets.admin-jwt-secret-id", "admin-jwt-secret").withProperty("app.admin.jwt-secret", "from-env-var");
        processor().postProcessEnvironment(on, null);
        assertThat(on.getProperty("app.admin.jwt-secret")).isEqualTo("a".repeat(48));
        assertThat(reads).containsExactly("jwt-secret", "database-password", "admin-jwt-secret");
    }

    /** [5-2] 관리자 비밀 ID 를 설정했는데 시크릿이 없으면 값이 아니라 ID 만 밝히고 기동 실패 */
    @Test
    void aMissingAdminSecretFailsStartupNamingOnlyTheId() {
        secrets.put("jwt-secret", "j".repeat(40));
        secrets.put("database-password", "db-pass");
        var env = gcpEnv().withProperty("app.secrets.admin-jwt-secret-id", "admin-jwt-secret");
        assertThatThrownBy(() -> processor().postProcessEnvironment(env, null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("admin-jwt-secret");
    }

    /** [6] 시크릿 ID 와 버전 지정 반영, ID 를 빈 값으로 두면 읽지 않고 환경변수 사용 */
    @Test
    void customIdsAndAVersionAreHonoured() {
        secrets.put("prod-jwt", "j".repeat(40));
        var env = gcpEnv().withProperty("app.secrets.jwt-secret-id", "prod-jwt")
                .withProperty("app.secrets.database-password-id", "")
                .withProperty("app.secrets.version", "3");
        processor().postProcessEnvironment(env, null);
        assertThat(seenVersion).isEqualTo("3");
        assertThat(reads).containsExactly("prod-jwt"); // 빈 ID 는 환경변수 값 유지
        assertThat(env.getProperty("app.jwt-secret")).isEqualTo("j".repeat(40));
    }

    /** [7] 시크릿이 없으면 시크릿 이름만 담은 예외로 기동 실패 (값 비노출) */
    @Test
    void aMissingSecretFailsStartupNamingTheSecretButNotAnyValue() {
        secrets.put("jwt-secret", "should-not-leak-into-the-message");
        assertThatThrownBy(() -> processor().postProcessEnvironment(gcpEnv(), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'database-password'")
                .hasMessageNotContaining("should-not-leak");
    }

    /** [8] 자격 증명 파일 설정(app.secrets.credentials-file)을 저장소에 전달 */
    @Test
    void passesTheCredentialsFileSettingToTheStore() {
        secrets.put("jwt-secret", "j".repeat(40));
        secrets.put("database-password", "x");
        processor().postProcessEnvironment(gcpEnv().withProperty("GOOGLE_APPLICATION_CREDENTIALS", "ignored-by-itself")
                .withProperty("app.secrets.credentials-file", "./gcp-key.json"), null);
        assertThat(seenCredentialsFile).isEqualTo("./gcp-key.json");
    }

    /** [9] project-id 가 없으면 GCP_PROJECT_ID 를 알리는 예외 */
    @Test
    void theProjectIdIsRequired() {
        var env = new MockEnvironment().withProperty("app.secrets.provider", "gcp");
        assertThatThrownBy(() -> processor().postProcessEnvironment(env, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("GCP_PROJECT_ID");
    }

    /** [10] 후처리기가 Spring Boot 팩토리에 등록되어 있음 */
    @Test
    void isRegisteredWithSpringBoot() {
        var names = SpringFactoriesLoader.loadFactoryNames(EnvironmentPostProcessor.class, getClass().getClassLoader());
        assertThat(names).contains(GcpSecretsEnvironmentPostProcessor.class.getName());
    }
}
