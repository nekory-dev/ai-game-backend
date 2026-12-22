package dev.abandoned.aigame.invite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.invite.repository.InviteCodeRepository;
import dev.abandoned.aigame.invite.repository.InviteUseRepository;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.support.ApiTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 초대 코드 발급, 검증, 소진의 규칙 검증 (코드는 해시로만 저장, 오류는 이유를 구분하지 않음, 동시 사용에도 횟수를 넘지 않음). */
class InviteServiceTest extends ApiTestBase {

    @Autowired InviteService invites;
    @Autowired InviteCodeRepository codes;
    @Autowired InviteUseRepository uses;
    @Autowired UserRepository users;

    private long newUserId() throws Exception { return users.findByEmail(newUser().email()).orElseThrow().getId(); }

    private static void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status().value()).isEqualTo(403);
            assertThat(e.code()).isEqualTo("INVITE_INVALID");
            assertThat(e.getMessage()).isEqualTo("초대 코드가 올바르지 않거나 사용할 수 없습니다.");
        });
    }

    /** [1] 발급한 코드는 4자씩 하이픈으로 나뉜 16자이고, DB 에는 원문 대신 64자 해시만 저장 */
    @Test
    void aCodeIsStoredOnlyAsAHash() {
        var issued = invites.issue("테스트", null, 1, null, 1L);
        assertThat(issued.code()).matches("([A-HJKMNP-Z2-9]{4}-){3}[A-HJKMNP-Z2-9]{4}");
        var stored = codes.findById(issued.id()).orElseThrow();
        assertThat(stored.getCodeHash()).hasSize(64).doesNotContain(issued.code().replace("-", "")).isNotEqualTo(issued.code());
        assertThat(stored.getNote()).isEqualTo("테스트");
    }

    /** [2] 입력은 대소문자, 하이픈, 공백을 무시 */
    @Test
    void theCodeIsMatchedLeniently() {
        var issued = invites.issue("", null, 1, null, null);
        assertThatCode(() -> invites.assertUsable(issued.code().toLowerCase(), "a@example.com")).doesNotThrowAnyException();
        assertThatCode(() -> invites.assertUsable(" " + issued.code().replace("-", " ") + " ", "a@example.com")).doesNotThrowAnyException();
    }

    /** [3] 없는 코드, 폐기된 코드, 만료된 코드, 이메일이 다른 코드는 모두 같은 응답으로 거절 */
    @Test
    void everyKindOfBadCodeLooksTheSame() {
        assertInvalid(() -> invites.assertUsable("AAAA-BBBB-CCCC-DDDD", "a@example.com"));

        var revoked = invites.issue("", null, 1, null, null);
        invites.revoke(revoked.id());
        assertInvalid(() -> invites.assertUsable(revoked.code(), "a@example.com"));

        var expired = invites.issue("", null, 1, System.currentTimeMillis() - 1000, null);
        assertInvalid(() -> invites.assertUsable(expired.code(), "a@example.com"));

        var bound = invites.issue("", "owner@example.com", 1, null, null);
        assertInvalid(() -> invites.assertUsable(bound.code(), "other@example.com"));
        assertThatCode(() -> invites.assertUsable(bound.code(), "OWNER@example.com")).as("email match ignores case").doesNotThrowAnyException();
    }

    /** [4] 가입 때 코드가 비어 있으면 통과 (코드는 로그인 뒤에 입력할 수 있음) */
    @Test
    void anEmptyCodeIsAllowedAtSignup() {
        assertThat(invites.required()).isFalse();
        assertThatCode(() -> invites.assertUsable(null, "a@example.com")).doesNotThrowAnyException();
        assertThatCode(() -> invites.assertUsable("  ", "a@example.com")).doesNotThrowAnyException();
    }

    /** [5] 소진하면 사용 횟수와 사용 기록이 남고 횟수를 다 쓰면 거절 */
    @Test
    void consumingRecordsTheUseAndStopsAtTheLimit() throws Exception {
        var issued = invites.issue("", null, 2, null, null);
        long first = newUserId();
        long second = newUserId();
        long third = newUserId();
        invites.consume(issued.code(), "a@example.com", first);
        invites.consume(issued.code(), "b@example.com", second);
        assertInvalid(() -> invites.consume(issued.code(), "c@example.com", third));
        assertThat(codes.findById(issued.id()).orElseThrow().getUsedCount()).isEqualTo(2);
        assertThat(uses.findById(first).orElseThrow().getInviteId()).isEqualTo(issued.id());
        assertThat(uses.findById(third)).isEmpty();
    }

    /** [6] 1회용 코드를 동시에 여러 요청이 써도 정확히 한 번만 성공 */
    @Test
    void aSingleUseCodeSurvivesAConcurrentRush() throws Exception {
        var issued = invites.issue("", null, 1, null, null);
        int n = 8;
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) ids.add(newUserId());
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (long id : ids) {
            results.add(pool.submit(() -> {
                go.await();
                try {
                    invites.consume(issued.code(), "x@example.com", id);
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            }));
        }
        go.countDown();
        int ok = 0;
        for (var f : results) if (f.get(20, TimeUnit.SECONDS)) ok++;
        pool.shutdownNow();
        assertThat(ok).isEqualTo(1);
        assertThat(codes.findById(issued.id()).orElseThrow().getUsedCount()).isEqualTo(1);
        assertThat(ids.stream().filter(id -> uses.findById(id).isPresent()).count()).isEqualTo(1);
    }

    /** [7] 사용 횟수 0 이하는 발급 거절 */
    @Test
    void aCodeMustAllowAtLeastOneUse() {
        assertThatThrownBy(() -> invites.issue("", null, 0, null, null)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(400));
    }
}
