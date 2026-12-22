package dev.abandoned.aigame.config;

import java.util.List;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 환경 변수에서 API 키 조회 (기본 구현, 로컬 개발용). 조회 순서 GEMINI_API_KEY, API_KEY, GOOGLE_API_KEY. 공백과 자리표시자는 무시. */
@Component
@ConditionalOnProperty(name = "app.secrets.provider", havingValue = "env", matchIfMissing = true)
public class EnvApiKeyResolver implements ApiKeyResolver {

    private static final List<String> NAMES = List.of("GEMINI_API_KEY", "API_KEY", "GOOGLE_API_KEY");

    private final Environment env;

    public EnvApiKeyResolver(Environment env) {
        this.env = env;
    }

    @Override
    public Optional<String> geminiKey() {
        return fromEnvironment(env);
    }

    /**
     * [1] 표준 변수명 순서대로 첫 번째 사용 가능한 키 조회
     *
     * @return 사용 가능한 키, 없으면 빈 Optional
     */
    public static Optional<String> fromEnvironment(Environment env) {
        return NAMES.stream().map(env::getProperty).filter(ApiKeyFilter::usable).findFirst();
    }
}
