package dev.abandoned.aigame.config.secrets;

import dev.abandoned.aigame.config.AppProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * {@code app.secrets.provider=gcp} 일 때 애플리케이션 컨텍스트 시작 전에 필요한 시크릿 (JWT 서명 비밀키, DB 비밀번호,
 * 메일 비밀번호, 관리자 세션 비밀키) 을 Google Secret Manager 에서 읽어 최우선 프로퍼티로 등록. 기동 시 한 번만 읽으므로 교체하려면 재시작 필요.
 * (Gemini API 키는 {@code SecretManagerApiKeyResolver} 가 주기적으로 갱신하며 별도 처리.)
 *
 * id 가 빈 시크릿은 건너뜀 (해당 값은 환경 변수에서 계속 읽음). 설정했는데 없는 시크릿은 id 만 밝히고 (값은 제외) 기동 실패.
 */
public class GcpSecretsEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "gcpSecretManager";
    private static final Log log = LogFactory.getLog(GcpSecretsEnvironmentPostProcessor.class);

    private final Function<AppProperties.Secrets, SecretStore> storeFactory;

    public GcpSecretsEnvironmentPostProcessor() {
        this(cfg -> new GcpSecretStore(cfg.getProjectId(), cfg.getVersion(), cfg.getCredentialsFile()));
    }

    /** @param storeFactory 설정에서 저장소 생성 (테스트에서 대체) */
    GcpSecretsEnvironmentPostProcessor(Function<AppProperties.Secrets, SecretStore> storeFactory) {
        this.storeFactory = storeFactory;
    }

    /** 설정 파일 (application.yml, .env) 로드 이후에 실행해 그 값을 참조. */
    @Override
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }

    /**
     * [1] Secret Manager 시크릿을 환경 프로퍼티로 등록
     *
     * provider 가 gcp 가 아니면 즉시 종료. 읽기를 마치면 저장소 클라이언트 반드시 닫음.
     *
     * @throws IllegalStateException 프로젝트 id 누락 또는 설정한 시크릿 부재 시 발생
     */
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        AppProperties.Secrets cfg = Binder.get(environment).bind("app.secrets", AppProperties.Secrets.class)
                .orElseGet(AppProperties.Secrets::new);
        if (!cfg.isGcp()) return;
        if (cfg.getProjectId() == null || cfg.getProjectId().isBlank()) {
            throw new IllegalStateException("app.secrets.provider=gcp requires GCP_PROJECT_ID (or app.secrets.project-id).");
        }

        Map<String, Object> loaded = new LinkedHashMap<>();
        SecretStore store = storeFactory.apply(cfg);
        try {
            load(store, cfg.getJwtSecretId(), "app.jwt-secret", loaded);
            load(store, cfg.getDatabasePasswordId(), "spring.datasource.password", loaded);
            load(store, cfg.getMailPasswordId(), "spring.mail.password", loaded);
            load(store, cfg.getAdminJwtSecretId(), "app.admin.jwt-secret", loaded);
            load(store, cfg.getPaymentSecretKeyId(), "app.payment.secret-key", loaded);
            load(store, cfg.getUserKeyEncryptionKeyId(), "app.user-key.encryption-key", loaded);
        } finally {
            if (store instanceof AutoCloseable c) {
                try { c.close(); } catch (Exception ignored) { /* best effort */ }
            }
        }
        environment.getPropertySources().addFirst(new MapPropertySource(SOURCE_NAME, loaded));
    }

    /**
     * [2] 시크릿 하나를 읽어 대상 프로퍼티에 담기
     *
     * id 가 비어 있으면 건너뜀. 값은 로그에 남기지 않고 id 와 프로퍼티명만 기록.
     *
     * @throws IllegalStateException 시크릿이 없거나 비어 있을 때 발생
     */
    private static void load(SecretStore store, String secretId, String property, Map<String, Object> into) {
        if (secretId == null || secretId.isBlank()) return;
        String value = store.read(secretId).filter(v -> !v.isBlank())
                .orElseThrow(() -> new IllegalStateException("Secret '" + secretId + "' was not found (or is empty) in Google Secret Manager."));
        into.put(property, value);
        log.info("Loaded secret '" + secretId + "' from Google Secret Manager into " + property);
    }
}
