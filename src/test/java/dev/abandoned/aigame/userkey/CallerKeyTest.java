package dev.abandoned.aigame.userkey;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** 호출 문맥(CallerKey) 검증: 범위 안에서만 묶이고, wrap 한 작업은 다른 스레드에서도 같은 문맥을 가진다. */
class CallerKeyTest {

    /** [1] 문맥 밖에서는 이용자 키가 없고, 안에서만 보인다 */
    @Test
    void theKeyIsBoundOnlyInsideTheScope() {
        assertThat(CallerKey.isUser()).isFalse();
        assertThat(CallerKey.current()).isNull();
        String seen = CallerKey.call("K1", CallerKey::current);
        assertThat(seen).isEqualTo("K1");
        assertThat(CallerKey.isUser()).isFalse();
    }

    /** [2] 키가 null 이면 문맥 없이 실행한다 */
    @Test
    void aNullKeyRunsWithoutAContext() {
        assertThat(CallerKey.call(null, CallerKey::isUser)).isFalse();
    }

    /** [3] 새 스레드는 문맥을 물려받지 않지만, wrap 한 작업은 제출 시점의 문맥으로 실행된다 */
    @Test
    void wrapCarriesTheContextToAnotherThread() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            String plain = CallerKey.call("K2", () -> {
                try { return pool.submit(CallerKey::current).get(5, TimeUnit.SECONDS); } catch (Exception e) { throw new IllegalStateException(e); }
            });
            String wrapped = CallerKey.call("K2", () -> {
                var task = CallerKey.wrap(CallerKey::current);
                try { return pool.submit(task::get).get(5, TimeUnit.SECONDS); } catch (Exception e) { throw new IllegalStateException(e); }
            });
            assertThat(plain).isNull();
            assertThat(wrapped).isEqualTo("K2");
        }
    }

    /** [4] 문맥이 없을 때 wrap 은 원래 작업을 그대로 돌려준다 (서비스 키 경로에 영향 없음) */
    @Test
    void wrapWithoutAContextIsTheSameTask() {
        Runnable r = () -> {};
        assertThat(CallerKey.wrap(r)).isSameAs(r);
    }
}
