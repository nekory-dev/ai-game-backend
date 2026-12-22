package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** OpaqueIds 검증: 세션별 불투명 id 생성과 역변환. */
class OpaqueIdsTest {

    /** [1] 같은 세션과 캐릭터는 같은 id, 세션이나 캐릭터가 다르면 다른 id */
    @Test
    void theIdIsStablePerSessionAndDiffersBetweenSessions() {
        assertThat(OpaqueIds.of("a", "noa")).isEqualTo(OpaqueIds.of("a", "noa"));
        assertThat(OpaqueIds.of("a", "noa")).isNotEqualTo(OpaqueIds.of("b", "noa"));
        assertThat(OpaqueIds.of("a", "noa")).isNotEqualTo(OpaqueIds.of("a", "rowan"));
    }

    /** [2] id 는 npc_ 접두사를 쓰고 캐릭터 이름을 포함하지 않음 */
    @Test
    void theIdDoesNotGiveTheCharacterAway() {
        assertThat(OpaqueIds.of("a", "noa")).startsWith("npc_").doesNotContainIgnoringCase("noa");
    }

    /** [3] 같은 세션에서만 불투명 id 를 실제 id 로 역변환 */
    @Test
    void anOpaqueIdCanBeResolvedBackToTheRealOne() {
        String opaque = OpaqueIds.of("a", "noa");
        assertThat(OpaqueIds.resolve("a", opaque, List.of("rowan", "noa", "echo"))).contains("noa");
        assertThat(OpaqueIds.resolve("other", opaque, List.of("rowan", "noa", "echo"))).isEmpty();
    }
}
