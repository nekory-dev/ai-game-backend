package dev.abandoned.aigame.game.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** DraftStore 검증: 게임별 최신 초안 1건 유지, 빈 텍스트 삭제, 갱신 간격, TTL, 사용자 단위 삭제, 전체 개수 상한. */
class DraftStoreTest {
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final DraftStore store = new DraftStore(now::get);

    /** [1] 게임별 최신 초안만 유지, 같은 게임 id 라도 사용자가 다르면 별도 초안 */
    @Test
    void onlyTheLatestDraftOfAGameIsKept() {
        store.put(1, "g", "첫 줄");
        now.addAndGet(500);
        store.put(1, "g", "두 번째");
        assertThat(store.get(1, "g")).isEqualTo("두 번째");
        assertThat(store.get(2, "g")).isNull();
        assertThat(store.size()).isEqualTo(1);
    }

    /** [2] 빈 텍스트 저장은 초안 삭제 */
    @Test
    void anEmptyTextClears() {
        store.put(1, "g", "abc");
        store.put(1, "g", "");
        assertThat(store.get(1, "g")).isNull();
        assertThat(store.size()).isZero();
    }

    /** [3] 마지막 갱신 후 150ms 미만이면 너무 이름(isTooSoon), 다른 게임은 무관 */
    @Test
    void updatesFasterThanEvery150msAreTooSoon() {
        assertThat(store.isTooSoon(1, "g")).isFalse();
        store.put(1, "g", "a");
        now.addAndGet(149);
        assertThat(store.isTooSoon(1, "g")).isTrue();
        now.addAndGet(1);
        assertThat(store.isTooSoon(1, "g")).isFalse();
        assertThat(store.isTooSoon(1, "other")).isFalse();
    }

    /** [4] 초안은 TTL(30분) 경과 후 조회 불가, sweep 으로 만료분 일괄 제거 */
    @Test
    void aDraftExpiresAfterThirtyMinutes() {
        store.put(1, "g", "abc");
        now.addAndGet(DraftStore.TTL_MS);
        assertThat(store.get(1, "g")).isEqualTo("abc");
        now.addAndGet(1);
        assertThat(store.get(1, "g")).isNull();

        store.put(1, "h", "x");
        now.addAndGet(DraftStore.TTL_MS + 1);
        store.sweep();
        assertThat(store.size()).isZero();
    }

    /** [5] clearUser 는 해당 사용자의 초안만 삭제 */
    @Test
    void aChangeOfTheGameDropsTheUsersDraftsOnly() {
        store.put(1, "g", "a");
        store.put(1, "h", "b");
        store.put(2, "g", "c");
        store.clearUser(1);
        assertThat(store.get(1, "g")).isNull();
        assertThat(store.get(1, "h")).isNull();
        assertThat(store.get(2, "g")).isEqualTo("c");
    }

    /** [6] 전체 초안 수가 MAX_DRAFTS 를 넘으면 가장 오래된 것부터 제거 */
    @Test
    void theTotalIsCappedByDroppingTheOldest() {
        for (int i = 0; i < DraftStore.MAX_DRAFTS; i++) {
            store.put(i, "g", "x");
            now.incrementAndGet();
        }
        assertThat(store.size()).isEqualTo(DraftStore.MAX_DRAFTS);
        store.put(-1, "g", "new");
        assertThat(store.size()).isEqualTo(DraftStore.MAX_DRAFTS);
        assertThat(store.get(-1, "g")).isEqualTo("new");
        assertThat(store.get(0, "g")).isNull();                       // 가장 오래된 초안이 밀려남
        assertThat(store.get(1, "g")).isEqualTo("x");
    }
}
