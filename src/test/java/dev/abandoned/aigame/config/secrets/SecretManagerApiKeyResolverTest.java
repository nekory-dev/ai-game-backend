package dev.abandoned.aigame.config.secrets;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.config.AppProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** SecretManagerApiKeyResolver 검증: 캐시와 갱신 주기, 갱신 실패 시 직전 값 유지, 환경변수 대체, 빈 값 처리. */
class SecretManagerApiKeyResolverTest {

    /** 시간을 직접 진행시키는 테스트용 시계. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    /** 내용과 실패 여부를 테스트가 제어하고 읽기 횟수를 세는 가짜 시크릿 저장소. */
    static final class FakeStore implements SecretStore {
        final Map<String, String> secrets = new HashMap<>();
        boolean failing;
        int reads;
        /** [1] 읽기 횟수 증가, failing 이면 예외, 아니면 시크릿 값 반환 */
        @Override public Optional<String> read(String id) {
            reads++;
            if (failing) throw new IllegalStateException("store down");
            return Optional.ofNullable(secrets.get(id));
        }
    }

    private final TestClock clock = new TestClock();
    private final FakeStore store = new FakeStore();
    private final MockEnvironment env = new MockEnvironment();
    private final AppProperties props = new AppProperties();

    /** [1] provider=gcp, 갱신 주기 300초로 리졸버 생성 */
    private SecretManagerApiKeyResolver resolver() {
        props.getSecrets().setProvider("gcp");
        props.getSecrets().setRefreshSeconds(300);
        return new SecretManagerApiKeyResolver(store, props, env, clock);
    }

    /** [2] 시크릿을 읽어 갱신 주기까지 캐시, 주기가 지나면 회전된 새 값 반영 */
    @Test
    void readsTheConfiguredSecretAndCachesItUntilTheRefreshInterval() {
        store.secrets.put("gemini-api-key", "key-1");
        var r = resolver();
        assertThat(r.geminiKey()).contains("key-1");
        assertThat(r.geminiKey()).contains("key-1");
        assertThat(store.reads).isEqualTo(1);

        store.secrets.put("gemini-api-key", "key-2"); // 키 교체
        clock.advance(Duration.ofSeconds(299));
        assertThat(r.geminiKey()).contains("key-1");
        clock.advance(Duration.ofSeconds(2));
        assertThat(r.geminiKey()).contains("key-2");
        assertThat(store.reads).isEqualTo(2);
    }

    /** [3] 갱신 실패 시 마지막 정상 키 유지, 호출마다 재시도하지 않음 */
    @Test
    void keepsTheLastGoodKeyWhenARefreshFails() {
        store.secrets.put("gemini-api-key", "key-1");
        var r = resolver();
        assertThat(r.geminiKey()).contains("key-1");
        store.failing = true;
        clock.advance(Duration.ofMinutes(10));
        assertThat(r.geminiKey()).contains("key-1");
        assertThat(r.geminiKey()).contains("key-1");
        assertThat(store.reads).isEqualTo(2); // 실패한 갱신을 호출마다 재시도하지 않음
    }

    /** [4] 시크릿을 읽을 수 없으면 환경변수 키로 대체 */
    @Test
    void fallsBackToTheEnvironmentWhenTheSecretCannotBeRead() {
        env.setProperty("GEMINI_API_KEY", "env-key");
        store.failing = true;
        assertThat(resolver().geminiKey()).contains("env-key");
    }

    /** [5] 시크릿도 환경변수 키도 없으면 키 없음 */
    @Test
    void missingSecretAndNoEnvironmentKeyMeansNoKey() {
        var r = resolver();
        assertThat(r.geminiKey()).isEmpty();
        assertThat(r.hasKey()).isFalse();
    }

    /** [6] 공백뿐인 시크릿 값은 없는 것으로 취급 */
    @Test
    void blankSecretValueIsTreatedAsMissing() {
        store.secrets.put("gemini-api-key", "   ");
        assertThat(resolver().geminiKey()).isEmpty();
    }

    /** [7] 사용자 지정 시크릿 ID 사용 */
    @Test
    void honoursACustomSecretId() {
        props.getSecrets().setGeminiApiKeyId("my-key");
        store.secrets.put("my-key", "custom");
        assertThat(resolver().geminiKey()).contains("custom");
    }
}
