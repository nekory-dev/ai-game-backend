package dev.abandoned.aigame.gemini;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.abandoned.aigame.gemini.support.GeminiText;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 캐시 해시 검증: 정적 프롬프트가 같을 때만 Gemini 캐시를 공유하므로, 키에 프롬프트가 읽는 모든 마일스톤 반영할 것. */
class CacheHashTest {
    private static final JsonNode PROFILE = JsonMapper.builder().build().readTree("{\"name\":\"Alex\",\"age\":\"22\",\"gender\":\"남성\"}");
    private static final JsonNode OFF = JsonMapper.builder().build().readTree("false");

    /**
     * [1] 고정 프로필과 에브 마일스톤 반영 모드로 캐시 해시 계산
     *
     * @param seen 확인된 마일스톤 목록
     */
    private static String hash(String... seen) {
        return GeminiText.generateCacheHash(PROFILE, OFF, OFF, List.of(seen), true);
    }

    /** [2] 프롬프트가 읽는 마일스톤 4종은 각각 해시를 바꾸고, ECHO_ENCOUNTERED 와 ECHO_REVEALED 도 서로 구분 */
    @Test
    void everyMilestoneThePromptReadsChangesTheKey() {
        String none = hash();
        for (String m : List.of("NOA_NAME_REVEALED", "ROWAN_LOVER_DECEASED", "ECHO_ENCOUNTERED", "ECHO_REVEALED")) {
            assertNotEquals(none, hash(m), m);
        }
        assertNotEquals(hash("ECHO_ENCOUNTERED"), hash("ECHO_REVEALED"));
    }

    /** [3] 원본 방식 키(마지막 인자 false)는 에브 마일스톤 무시 */
    @Test
    void theOriginalKeyIgnoresTheEchoMilestones() {
        // Node 원본 녹화 시나리오와의 호환을 위해 기존 키 유지
        assertEquals(GeminiText.generateCacheHash(PROFILE, OFF, OFF, List.of(), false),
                GeminiText.generateCacheHash(PROFILE, OFF, OFF, List.of("ECHO_REVEALED"), false));
    }

    /** [4] 마일스톤 순서와 프롬프트와 무관한 마일스톤은 해시에 영향 없음 */
    @Test
    void orderAndUnrelatedMilestonesDoNotMatter() {
        assertEquals(hash("ECHO_REVEALED", "NOA_NAME_REVEALED"), hash("NOA_NAME_REVEALED", "SOMETHING_ELSE", "ECHO_REVEALED"));
    }
}
