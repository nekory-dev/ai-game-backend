package dev.abandoned.aigame;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.abandoned.aigame.support.ApiTestBase;

/** 세이브 API(/api/saves) 검증: 원문 그대로 저장, 슬롯 검증, 사용자 격리, 크기 제한. */
class SavesApiTest extends ApiTestBase {

    /** [1] 세이브 데이터 원문 보존, 사용자별 격리, 잘못된 JSON 거부, 삭제 */
    @Test
    void storesVerbatimPerUserAndIsolatesUsers() throws Exception {
        var a = newUser();
        var b = newUser();
        // 공백, 키 순서, 유니코드를 바이트 단위로 그대로 보존
        String data = "{ \"gameId\" : \"g1\",\n  \"messages\":[{\"role\":\"user\",\"content\":\"안녕 😀\"}] }";
        as(a, jsonBody(put("/api/saves/2"), Map.of("data", data))).andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        as(a, jsonBody(put("/api/saves/-1"), Map.of("data", data))).andExpect(status().isOk());
        as(a, jsonBody(put("/api/saves/2"), Map.of("data", "not json")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("data: data must be valid JSON"));

        as(a, get("/api/saves")).andExpect(status().isOk())
                .andExpect(jsonPath("$.saves", hasSize(2)))
                .andExpect(jsonPath("$.saves[?(@.slot==2)].data").value(data))
                .andExpect(jsonPath("$.saves[0].updatedAt").isNumber());
        as(b, get("/api/saves")).andExpect(jsonPath("$.saves", hasSize(0)));

        as(a, delete("/api/saves/2")).andExpect(status().isOk());
        as(a, get("/api/saves")).andExpect(jsonPath("$.saves", hasSize(1)));
    }

    /** [2] 같은 슬롯 재저장 시 행 1개 유지, 마지막 값으로 덮어쓰기 */
    @Test
    void overwriteKeepsOneRowPerSlot() throws Exception {
        var a = newUser();
        as(a, jsonBody(put("/api/saves/5"), Map.of("data", "{\"v\":1}"))).andExpect(status().isOk());
        as(a, jsonBody(put("/api/saves/5"), Map.of("data", "{\"v\":2}"))).andExpect(status().isOk());
        as(a, get("/api/saves")).andExpect(jsonPath("$.saves", hasSize(1))).andExpect(jsonPath("$.saves[0].data").value("{\"v\":2}"));
    }

    /** [3] 슬롯 범위(-1~99 허용)와 본문 data 필드 검증, 후행 문자가 붙은 JSON 거부 */
    @Test
    void validatesSlotAndBody() throws Exception {
        var a = newUser();
        for (String bad : new String[] {"-2", "100", "abc", "1.5"}) {
            as(a, jsonBody(put("/api/saves/" + bad), Map.of("data", "{}")))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("Invalid slot."));
            as(a, delete("/api/saves/" + bad)).andExpect(status().isBadRequest());
        }
        as(a, jsonBody(put("/api/saves/0"), Map.of("data", "{}"))).andExpect(status().isOk());
        as(a, jsonBody(put("/api/saves/99"), Map.of("data", "{}"))).andExpect(status().isOk());
        as(a, jsonBody(put("/api/saves/1"), "{}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", startsWith("data: ")));
        as(a, jsonBody(put("/api/saves/1"), Map.of("data", 5))).andExpect(status().isBadRequest());
        // 뒤에 문자가 붙은 JSON 은 무효
        as(a, jsonBody(put("/api/saves/1"), Map.of("data", "{} x"))).andExpect(status().isBadRequest());
    }

    /** [4] data 한도 초과 400, 본문 10MB 초과 413 */
    @Test
    void rejectsOversizedPayloads() throws Exception {
        var a = newUser();
        // 9,000,001자: 본문 10MB 상한은 통과하지만 data 한도 초과 -> 400
        String big = "\"" + "a".repeat(9_000_001) + "\"";
        as(a, jsonBody(put("/api/saves/1"), Map.of("data", big))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", startsWith("data: ")));
        // 본문 10MB 초과 -> 413
        String huge = "a".repeat(10 * 1024 * 1024 + 10);
        as(a, jsonBody(put("/api/saves/1"), "{\"data\":\"" + huge + "\"}")).andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.error").value("Payload too large."));
    }
}
