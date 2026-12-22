package dev.abandoned.aigame.config.secrets;

import dev.abandoned.aigame.config.ApiKeyResolver;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.config.EnvApiKeyResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Google Secret Manager 에서 Gemini API 키 조회. {@code app.secrets.refresh-seconds} 마다 다시 읽어 키 교체를 재시작 없이 반영.
 * 갱신 실패 시 마지막 정상 키 유지 (값 없이 실패만 로그). 최초 조회부터 실패하면 환경 변수
 * (GEMINI_API_KEY / API_KEY / GOOGLE_API_KEY) 의 키로 대체.
 */
@Component
@ConditionalOnProperty(name = "app.secrets.provider", havingValue = "gcp")
public class SecretManagerApiKeyResolver implements ApiKeyResolver {
    private static final Logger log = LoggerFactory.getLogger(SecretManagerApiKeyResolver.class);

    private final SecretStore store;
    private final String secretId;
    private final Duration refresh;
    private final Environment env;
    private final Clock clock;

    private String cached;
    private Instant fetchedAt = Instant.MIN;

    @Autowired
    public SecretManagerApiKeyResolver(SecretStore store, AppProperties props, Environment env) {
        this(store, props, env, Clock.systemUTC());
    }

    /** 시계 주입용 생성자. 갱신 주기는 최소 1초로 보정. */
    SecretManagerApiKeyResolver(SecretStore store, AppProperties props, Environment env, Clock clock) {
        this.store = store;
        this.secretId = props.getSecrets().getGeminiApiKeyId();
        this.refresh = Duration.ofSeconds(Math.max(1, props.getSecrets().getRefreshSeconds()));
        this.env = env;
        this.clock = clock;
    }

    /**
     * [1] Gemini API 키 조회 (캐시 + 주기 갱신)
     *
     * 캐시가 없거나 갱신 주기가 지나면 저장소에서 다시 읽음. 시크릿 id 가 비어 있으면 저장소를 건너뜀.
     * 저장소 조회가 비어 있거나 실패해도 마지막 정상 키를 유지하고, 캐시가 전혀 없으면 환경 변수로 대체.
     *
     * @return 사용 가능한 키, 없으면 빈 Optional
     */
    @Override
    public synchronized Optional<String> geminiKey() {
        Instant now = clock.instant();
        if (secretId != null && !secretId.isBlank() && (cached == null || Duration.between(fetchedAt, now).compareTo(refresh) >= 0)) {
            try {
                Optional<String> value = store.read(secretId).filter(v -> !v.isBlank());
                if (value.isPresent()) {
                    cached = value.get();
                } else {
                    log.error("Secret '{}' was not found (or is empty) in Google Secret Manager.", secretId);
                }
            } catch (RuntimeException e) {
                log.error("Could not read secret '{}' from Google Secret Manager: {}", secretId, e.getClass().getSimpleName());
            }
            fetchedAt = now; // 실패 후에도 조회 시각 갱신 (장애 난 저장소를 요청마다 두드리지 않기 위함)
        }
        if (cached != null) return Optional.of(cached);
        return EnvApiKeyResolver.fromEnvironment(env);
    }
}
