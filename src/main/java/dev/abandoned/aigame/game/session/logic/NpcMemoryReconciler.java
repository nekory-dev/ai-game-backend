package dev.abandoned.aigame.game.session.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * NPC 기억(npcMemory) 중복 정리: 괄호 표기와 띄어쓰기만 다른 이름은 같은 인물로 보고 가장 최근에 갱신된 기억 하나만 남긴다.
 * 갱신 시각은 status 밖의 npcMemoryAt 에 보관한다 (프롬프트, 클라이언트 뷰, 골든 테스트 대상에 섞이지 않게 하기 위함).
 */
public final class NpcMemoryReconciler {
    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    private NpcMemoryReconciler() {}

    /** 한 키의 후보: 위치는 병합된 맵에서의 순서 */
    private record Entry(String key, JsonNode text, long at, int position) {}

    /**
     * [1] 병합이 끝난 상태의 npcMemory 정리와 갱신 시각 기록
     *
     * 이전 턴과 문장이 같은 항목은 기존 시각을 유지하고, 새로 생겼거나 문장이 바뀐 항목은 now 로 기록한다.
     * 같은 인물(정규화한 이름이 같은 키)이 여럿이면 시각이 가장 늦은 항목을 남기고, 시각이 같으면 맵에서 뒤에 있는 항목을 남긴다.
     * 시각 기록이 없는 기존 항목은 0 으로 취급한다.
     *
     * @param state 병합 결과가 반영된 게임 상태
     * @param previousMemory 이번 턴 이전의 npcMemory (없으면 null)
     * @param now 이번 턴 시각 (epoch millis)
     */
    public static void reconcile(GameState state, JsonNode previousMemory, long now) {
        JsonNode memory = state.status().path("npcMemory");
        if (!memory.isObject()) return;
        ObjectNode meta = state.npcMemoryAt();

        Map<String, Entry> winners = new LinkedHashMap<>();
        int position = 0;
        for (Map.Entry<String, JsonNode> e : memory.properties()) {
            String key = e.getKey();
            boolean unchanged = previousMemory != null && previousMemory.has(key) && previousMemory.get(key).equals(e.getValue());
            long at = unchanged ? meta.path(key).asLong(0) : now;
            Entry entry = new Entry(key, e.getValue(), at, position++);
            String norm = TurnLogic.normalizeName(key);
            String group = norm.isEmpty() ? key : norm;
            Entry current = winners.get(group);
            if (current == null || entry.at() >= current.at()) winners.put(group, entry);
        }

        List<Entry> ordered = new ArrayList<>(winners.values());
        ordered.sort((a, b) -> Integer.compare(a.position(), b.position()));
        ObjectNode cleaned = F.objectNode();
        ObjectNode newMeta = F.objectNode();
        for (Entry e : ordered) {
            cleaned.set(e.key(), e.text());
            newMeta.put(e.key(), e.at());
        }
        ((ObjectNode) state.status()).set("npcMemory", cleaned);
        state.npcMemoryAt(newMeta);
    }

    /**
     * [2] 이름으로 기억 조회 (정확히 같은 키 우선, 없으면 정규화한 이름이 같은 키)
     *
     * @return 기억 문장, 없으면 null
     */
    public static JsonNode find(JsonNode memory, String name) {
        if (!memory.isObject() || name == null) return null;
        if (memory.has(name)) return memory.get(name);
        String norm = TurnLogic.normalizeName(name);
        if (norm.isEmpty()) return null;
        for (Map.Entry<String, JsonNode> e : memory.properties()) {
            if (TurnLogic.normalizeName(e.getKey()).equals(norm)) return e.getValue();
        }
        return null;
    }
}
