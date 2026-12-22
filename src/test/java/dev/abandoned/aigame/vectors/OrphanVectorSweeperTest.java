package dev.abandoned.aigame.vectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.vectors.job.OrphanVectorSweeper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** OrphanVectorSweeper 검증: 사라진 게임의 오래된 기억만 삭제, 살아 있는 게임의 기억과 최근 기억은 유지. */
@Import(FakeGeminiConfig.class)
class OrphanVectorSweeperTest extends ApiTestBase {

    @Autowired OrphanVectorSweeper sweeper;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트", "background", "샘플 배경 문단입니다. 실제 서사 데이터는 비공개이며, 이 문단은 구조 시연용입니다.", "initialTier", 45);

    /**
     * [1] 지정 게임 ID 로 벡터 1건 저장 (200 확인)
     *
     * @param timestamp 기억 생성 시각(epoch ms)
     */
    private void saveVector(Session s, String gameId, String id, long timestamp) throws Exception {
        as(s, jsonBody(post("/api/vectors"), Map.of("id", id, "gameId", gameId, "role", "turn", "content", "memory " + id,
                "embedding", List.of(0.1, 0.2, 0.3), "timestamp", (double) timestamp))).andExpect(status().isOk());
    }

    /**
     * [2] 게임 ID 의 저장 벡터 수 조회
     *
     * @return records 배열 길이
     */
    private int count(Session s, String gameId) throws Exception {
        JsonNode body = json.readTree(as(s, get("/api/vectors?gameId=" + gameId)).andReturn().getResponse().getContentAsString());
        return body.get("records").size();
    }

    /** [3] 존재하지 않는 게임의 3일 지난 기억만 삭제, 살아 있는 게임과 저장 중일 수 있는 최근 기억은 유지, 재실행 시 0건 */
    @Test
    void removesOnlyOldMemoriesOfGamesThatNoLongerExist() throws Exception {
        Session s = register(uniqueEmail());
        String live = json.readTree(as(s, jsonBody(post("/api/game/sessions"), Map.of("profile", ALEX))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("sessionId").stringValue();
        long now = System.currentTimeMillis();
        long old = now - 3 * 24 * 3600_000L;

        saveVector(s, live, "live-old", old);                    // 살아 있는 게임은 가장 오래된 기억도 유지
        saveVector(s, "game_gone_1", "gone-old", old);           // 없는 게임 + 오래됨: 삭제 대상
        saveVector(s, "game_gone_2", "gone-old-2", old);
        saveVector(s, "game_gone_1", "gone-new", now - 60_000);  // 없는 게임이지만 저장 중일 수 있는 최근 기억: 유지

        assertThat(sweeper.sweep()).isGreaterThanOrEqualTo(2);

        assertThat(count(s, live)).isEqualTo(1);
        assertThat(count(s, "game_gone_2")).isZero();
        assertThat(count(s, "game_gone_1")).isEqualTo(1);        // 최근 기억 1건만 남음
        assertThat(sweeper.sweep()).isZero();                    // 추가 삭제 없음
    }
}
