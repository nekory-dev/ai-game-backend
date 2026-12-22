package dev.abandoned.aigame;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.abandoned.aigame.vectors.dto.ScoredMemory;
import dev.abandoned.aigame.vectors.service.VectorService;

import dev.abandoned.aigame.support.ApiTestBase;

/** 벡터 API(/api/vectors) 검증: 저장, 검색, 이름 변경, 삭제, 통계, 양자화, 사용자 격리. */
class VectorsApiTest extends ApiTestBase {

    @Autowired VectorService vectorService;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    /**
     * [1] 벡터 저장 요청 본문 생성
     *
     * @param emb 임베딩 원본 값
     * @param ts 타임스탬프
     * @return role=turn, content="c-{id}" 고정의 요청 맵
     */
    private Map<String, Object> rec(String id, String gameId, List<? extends Number> emb, long ts) {
        return Map.of("id", id, "gameId", gameId, "role", "turn", "content", "c-" + id, "embedding", emb, "timestamp", ts);
    }

    /** [2] 저장, 유사도 검색, 게임 ID 변경, 임시 게임 purge, 개별 삭제 흐름 */
    @Test
    void saveSearchRenameDeletePurge() throws Exception {
        var a = newUser();
        as(a, jsonBody(post("/api/vectors"), rec("1", "temp_a", List.of(1, 0, 0), 1))).andExpect(status().isOk());
        as(a, jsonBody(post("/api/vectors"), rec("2", "temp_a", List.of(0, 1, 0), 2))).andExpect(status().isOk());

        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 0.1, 0), "gameId", "temp_a", "limit", 3, "threshold", 0.7)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records", hasSize(1)))
                .andExpect(jsonPath("$.records[0].id").value("1"))
                .andExpect(jsonPath("$.records[0].content").value("c-1"))
                .andExpect(jsonPath("$.records[0].embedding[0]").value(127))
                .andExpect(jsonPath("$.records[0].scale").isNumber());

        as(a, jsonBody(post("/api/vectors/rename"), Map.of("oldGameId", "temp_a", "newGameId", "slot_1"))).andExpect(status().isOk());
        as(a, get("/api/vectors/stats?gameId=slot_1")).andExpect(jsonPath("$.count").value(2));

        as(a, jsonBody(post("/api/vectors"), rec("3", "temp_b", List.of(1, 1, 1), 3))).andExpect(status().isOk());
        as(a, jsonBody(post("/api/vectors/purge-temp"), "{}")).andExpect(status().isOk());
        as(a, get("/api/vectors/stats")).andExpect(jsonPath("$.count").value(2));

        as(a, delete("/api/vectors/slot_1/1")).andExpect(status().isOk());
        as(a, get("/api/vectors?gameId=slot_1")).andExpect(jsonPath("$.records", hasSize(1)));
    }

    /** [3] 검색 기본값(limit 3, threshold 0.7), 동점 시 최신 우선, limit 범위 검증, 길이가 다른 쿼리 제외 */
    @Test
    void searchDefaultsLimitThresholdAndTieBreak() throws Exception {
        var a = newUser();
        // 동일 벡터 3개는 점수가 같으므로 timestamp 가 최신인 쪽을 앞에 정렬
        for (int i = 1; i <= 3; i++) as(a, jsonBody(post("/api/vectors"), rec("v" + i, "g", List.of(1, 2, 3), i * 10L))).andExpect(status().isOk());
        as(a, jsonBody(post("/api/vectors"), rec("far", "g", List.of(-1, -2, -3), 99))).andExpect(status().isOk());

        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3), "gameId", "g")))
                .andExpect(jsonPath("$.records[*].id", contains("v3", "v2", "v1"))); // 기본 limit 3, threshold 0.7
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3), "gameId", "g", "limit", 2)))
                .andExpect(jsonPath("$.records", hasSize(2)));
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3), "gameId", "g", "threshold", -1, "limit", 50)))
                .andExpect(jsonPath("$.records", hasSize(4)));
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3), "gameId", "g", "limit", 0)))
                .andExpect(status().isBadRequest());
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3), "gameId", "g", "limit", 51)))
                .andExpect(status().isBadRequest());
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3), "gameId", "g", "limit", 1.5)))
                .andExpect(status().isBadRequest());
        // 저장 벡터보다 긴 쿼리는 어떤 것과도 매칭되지 않음 (JS 구현에서는 NaN)
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 2, 3, 4), "gameId", "g", "threshold", -1)))
                .andExpect(jsonPath("$.records", hasSize(0)));
    }

    /** [4] margin 지정 시 최고 점수보다 margin 이상 낮은 결과 제외, 미지정이면 무제한, 음수는 400 */
    @Test
    void marginDropsWeakHitsBehindAStrongOneAndIsOptional() throws Exception {
        var a = newUser();
        as(a, jsonBody(post("/api/vectors"), rec("best", "m", List.of(1, 0, 0), 1))).andExpect(status().isOk());
        as(a, jsonBody(post("/api/vectors"), rec("close", "m", List.of(1, 0.1, 0), 2))).andExpect(status().isOk());   // ~0.995
        as(a, jsonBody(post("/api/vectors"), rec("weak", "m", List.of(1, 1, 0), 3))).andExpect(status().isOk());       // ~0.707

        // margin 없음: threshold 이상 전부, 점수 높은 순
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 0, 0), "gameId", "m", "threshold", 0.6, "limit", 5)))
                .andExpect(jsonPath("$.records[*].id", contains("best", "close", "weak")));
        // margin 0.1: "weak" 는 최고점보다 0.29 낮아 제외, "close" 는 유지
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 0, 0), "gameId", "m", "threshold", 0.6, "limit", 5, "margin", 0.1)))
                .andExpect(jsonPath("$.records[*].id", contains("best", "close")));
        // margin 0.5: 3개 모두 유지, 음수 margin 은 거부
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 0, 0), "gameId", "m", "threshold", 0.6, "limit", 5, "margin", 0.5)))
                .andExpect(jsonPath("$.records", hasSize(3)));
        as(a, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 0, 0), "gameId", "m", "margin", -0.1)))
                .andExpect(status().isBadRequest());
    }

    /** [4-1] 제외 조건에 걸린 기억은 최고 점수와 margin 계산에도 들어가지 않는다 (최근 기록의 턴이 오래된 관련 기억을 밀어내지 않게) */
    @Test
    void excludedMemoriesDoNotSetTheMarginFloor() throws Exception {
        var a = newUser();
        long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, a.email());
        as(a, jsonBody(post("/api/vectors"), rec("recent", "x", List.of(1, 0, 0), 1))).andExpect(status().isOk());        // 점수 1.0, 최근 기록에 있는 턴
        as(a, jsonBody(post("/api/vectors"), rec("old1", "x", List.of(1, 0.882, 0), 2))).andExpect(status().isOk());    // ~0.75
        as(a, jsonBody(post("/api/vectors"), rec("old2", "x", List.of(1, 0.963, 0), 3))).andExpect(status().isOk());    // ~0.72
        double[] q = {1, 0, 0};

        // 제외 없음: 최고점 1.0 기준으로 margin 0.07 컷오프가 0.93 이라 오래된 기억이 모두 탈락
        assertThat(vectorService.searchMemories(userId, "x", q, 3, 0.6, 0.07, null)).extracting(ScoredMemory::id).containsExactly("recent");
        // 최근 턴을 먼저 제외: 남은 후보 중 최고점 0.75 기준으로 판정
        assertThat(vectorService.searchMemories(userId, "x", q, 3, 0.6, 0.07, c -> c.equals("c-recent")))
                .extracting(ScoredMemory::id).containsExactly("old1", "old2");
        // 점수가 함께 내려온다
        assertThat(vectorService.searchMemories(userId, "x", q, 1, 0.6, 0.07, c -> c.equals("c-recent")).get(0).score()).isBetween(0.74, 0.76);
    }

    /** [5] 임베딩 int8 양자화 결과와 scale 이 원본(JS) 구현과 일치 */
    @Test
    void quantizationMatchesTheOriginal() throws Exception {
        var a = newUser();
        as(a, jsonBody(post("/api/vectors"), rec("q", "g", List.of(0.5, -0.25, 0.125, 0), 1))).andExpect(status().isOk());
        // maxAbs 0.5 -> factor 254 -> [127, -63.5 -> -63 (JS 는 .5 를 올림), 31.75 -> 32, 0], 저장 scale = 1/254
        as(a, get("/api/vectors?gameId=g")).andExpect(jsonPath("$.records[0].embedding", contains(127, -63, 32, 0)))
                .andExpect(jsonPath("$.records[0].scale").value(1.0 / 254));
    }

    /** [6] 통계 totalSize 추정치가 JSON.stringify 길이 기준 계산과 일치 */
    @Test
    void statsHeuristicMatchesJsonStringifyLength() throws Exception {
        var a = newUser();
        as(a, jsonBody(post("/api/vectors"), Map.of("id", "i", "gameId", "g", "role", "model", "content", "a\"b\n한",
                "embedding", List.of(1, 0), "timestamp", 1700000000000L))).andExpect(status().isOk());
        // scale = 1/127, 기준 JSON: {"id":"i","gameId":"g","role":"model","content":"a\"b\n한","scale":<s>,"timestamp":1700000000000,"embedding":[]}
        String scale = dev.abandoned.aigame.common.JsFormat.number(1.0 / 127);
        String json = "{\"id\":\"i\",\"gameId\":\"g\",\"role\":\"model\",\"content\":\"a\\\"b\\n한\",\"scale\":" + scale
                + ",\"timestamp\":1700000000000,\"embedding\":[]}";
        as(a, get("/api/vectors/stats?gameId=g")).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1)).andExpect(jsonPath("$.modelCount").value(1))
                .andExpect(jsonPath("$.userCount").value(0)).andExpect(jsonPath("$.quantizedCount").value(1))
                .andExpect(jsonPath("$.totalSize").value(2 + json.length()));
    }

    /** [7] 사용자별 데이터 격리(조회, 삭제)와 저장 요청 필드 검증(400) */
    @Test
    void isolatesUsersAndValidates() throws Exception {
        var a = newUser();
        var b = newUser();
        as(a, jsonBody(post("/api/vectors"), rec("1", "g", List.of(1, 0), 1))).andExpect(status().isOk());
        as(b, jsonBody(post("/api/vectors"), rec("1", "g", List.of(0, 1), 1))).andExpect(status().isOk()); // 같은 id, 다른 사용자
        as(b, jsonBody(post("/api/vectors/search"), Map.of("embedding", List.of(1, 0), "gameId", "g")))
                .andExpect(jsonPath("$.records", hasSize(0)));
        as(a, get("/api/vectors")).andExpect(jsonPath("$.records", hasSize(1)));
        as(b, delete("/api/vectors?gameId=g")).andExpect(status().isOk());
        as(a, get("/api/vectors")).andExpect(jsonPath("$.records", hasSize(1)));
        as(b, delete("/api/vectors/g/1")).andExpect(status().isOk());
        as(a, get("/api/vectors")).andExpect(jsonPath("$.records", hasSize(1)));

        as(a, jsonBody(post("/api/vectors"), Map.of("id", "x"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("gameId: ")));
        as(a, jsonBody(post("/api/vectors"), Map.of("id", "x", "gameId", "g", "role", "robot", "content", "c", "embedding", List.of(1), "timestamp", 1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", startsWith("role: ")));
        as(a, jsonBody(post("/api/vectors"), Map.of("id", "x", "gameId", "g", "role", "user", "content", "c", "embedding", List.of(), "timestamp", 1)))
                .andExpect(status().isBadRequest());
        // gameId 생략 시 해당 사용자의 전체 벡터 삭제
        as(a, delete("/api/vectors")).andExpect(status().isOk());
        as(a, get("/api/vectors")).andExpect(jsonPath("$.records", hasSize(0)));
    }

    /** [8] 이름 변경 시 충돌하는 행은 덮어쓰고, 같은 이름으로의 변경은 무시 */
    @Test
    void renameOverwritesCollidingRowsAndIgnoresSameName() throws Exception {
        var a = newUser();
        as(a, jsonBody(post("/api/vectors"), rec("1", "old", List.of(1, 0), 1))).andExpect(status().isOk());
        as(a, jsonBody(post("/api/vectors"), rec("1", "new", List.of(0, 1), 2))).andExpect(status().isOk());
        as(a, jsonBody(post("/api/vectors"), rec("2", "new", List.of(0, 1), 3))).andExpect(status().isOk());

        as(a, jsonBody(post("/api/vectors/rename"), Map.of("oldGameId", "new", "newGameId", "new"))).andExpect(status().isOk());
        as(a, get("/api/vectors?gameId=new")).andExpect(jsonPath("$.records", hasSize(2)));

        as(a, jsonBody(post("/api/vectors/rename"), Map.of("oldGameId", "old", "newGameId", "new"))).andExpect(status().isOk());
        as(a, get("/api/vectors?gameId=old")).andExpect(jsonPath("$.records", hasSize(0)));
        as(a, get("/api/vectors?gameId=new")).andExpect(jsonPath("$.records", hasSize(2)))
                .andExpect(jsonPath("$.records[?(@.id=='1')].content").value("c-1")); // 이름이 바뀐 행이 기존 "new/1" 을 대체
    }
}
