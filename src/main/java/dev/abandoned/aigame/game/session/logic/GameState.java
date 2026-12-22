package dev.abandoned.aigame.game.session.logic;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게임 1건의 실제(가리지 않은) 상태. 클라이언트의 비정형 상태를 다루던 규칙(Gemini 서비스)이 그대로 쓸 수 있도록 JSON 문서로 보관한다.
 * 서버 내부 전용이며 브라우저에는 가림 처리된 뷰만 내려간다.
 */
public final class GameState {

    public static final int SCHEMA_VERSION = 1;
    /** 언어 값이 없는 이전 게임의 기본 언어 */
    public static final String DEFAULT_LANGUAGE = "ko";
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final ObjectNode root;

    private GameState(ObjectNode root) {
        this.root = root;
    }

    /**
     * [1] 새 게임 상태 생성 (마일스톤, 티어 오버라이드, 이스터에그 플래그, 캐시 정보 초기화)
     */
    public static GameState create(ObjectNode profile, ArrayNode coreData, ObjectNode status) {
        ObjectNode root = F.objectNode();
        root.set("profile", profile);
        root.set("coreData", coreData);
        root.set("status", status);
        root.set("seenMilestones", F.arrayNode());
        root.set("tierOverrides", F.objectNode());
        root.put("isEasterEggActive", false);
        root.put("isRowanEasterEggActive", false);
        root.put("rowanFuryTriggered", false);
        root.set("cacheNames", pair(null, null));
        root.set("cacheHashes", pair(null, null));
        root.set("pass2Failed", tools.jackson.databind.node.NullNode.getInstance());
        return new GameState(root);
    }

    /**
     * [2] 저장된 JSON 문자열을 상태로 복원
     */
    public static GameState parse(String json) {
        return new GameState((ObjectNode) MAPPER.readTree(json));
    }

    public String toJson() {
        return root.toString();
    }

    public GameState copy() {
        return new GameState(root.deepCopy());
    }

    // ------------------------------------------------------------------ parts

    public ObjectNode profile() { return (ObjectNode) root.get("profile"); }
    public String playerName() { return profile().path("name").asString(""); }

    /** 기본 코어 데이터 (이스터에그 로어 변경 전). */
    public ArrayNode coreData() { return (ArrayNode) root.get("coreData"); }
    public void coreData(ArrayNode v) { root.set("coreData", v); }

    /** NPC 기억별 마지막 갱신 시각 (키는 npcMemory 키와 같고 값은 epoch millis). 없던 게임이면 빈 객체. */
    public ObjectNode npcMemoryAt() {
        JsonNode v = root.get("npcMemoryAt");
        return v instanceof ObjectNode o ? o : F.objectNode();
    }
    public void npcMemoryAt(ObjectNode v) { root.set("npcMemoryAt", v); }

    public ObjectNode status() { return (ObjectNode) root.get("status"); }
    public void status(ObjectNode v) { root.set("status", v); }

    /**
     * [3] 달성한 마일스톤 키 목록 조회 (복사본)
     */
    public List<String> seenMilestones() {
        List<String> out = new ArrayList<>();
        for (JsonNode n : root.get("seenMilestones")) out.add(n.stringValue());
        return out;
    }

    /**
     * [4] 마일스톤 키 병합 저장 (중복 제거, 기존 순서 유지)
     */
    public void addMilestones(Iterable<String> milestones) {
        Set<String> merged = new LinkedHashSet<>(seenMilestones());
        milestones.forEach(merged::add);
        ArrayNode arr = F.arrayNode();
        merged.forEach(arr::add);
        root.set("seenMilestones", arr);
    }

    /** [Quill] 선택 대기 중 여부 (Noa의 부탁에 수락 또는 거절이 필요한 상태, 대기 중에는 일반 입력을 받지 않는다) */
    public boolean quillPending() { return root.path("quillPending").asBoolean(false); }
    public void quillPending(boolean v) { root.put("quillPending", v); }
    /** [Quill] 정수 값 (askFails, lastAsk, appearances), 없으면 0 */
    public int quillInt(String key) { return root.path(key).asInt(0); }
    public void quillInt(String key, int v) { root.put(key, v); }
    /** [Quill] 이번 턴 프롬프트에 주입한 지시 키 (표지 검증용, 턴이 끝나면 비움) */
    public List<String> quillDirectives() {
        List<String> out = new ArrayList<>();
        for (JsonNode n : root.path("quillDirectives")) out.add(n.stringValue());
        return out;
    }
    public void quillDirectives(List<String> keys) {
        ArrayNode arr = F.arrayNode();
        keys.forEach(arr::add);
        root.set("quillDirectives", arr);
    }

    /** 이름(한글) -> 영문 이름. 플레이어와 추가, 승격 인물의 화면 보조 표기용이며 AI 프롬프트에는 넣지 않는다. 없으면 빈 객체 */
    public ObjectNode englishNames() {
        JsonNode n = root.get("englishNames");
        if (n instanceof ObjectNode o) return o;
        ObjectNode created = F.objectNode();
        root.set("englishNames", created);
        return created;
    }
    public String englishNameFor(String koreanName) {
        JsonNode n = root.path("englishNames").get(koreanName);
        return n == null ? null : n.asString(null);
    }
    public void putEnglishName(String koreanName, String english) {
        if (koreanName == null || koreanName.isBlank() || english == null || english.isBlank()) return;
        englishNames().put(koreanName, english);
    }

    public ObjectNode tierOverrides() { return (ObjectNode) root.get("tierOverrides"); }

    /** 게임 언어 (생성 때 고정, 값이 없는 이전 게임은 한국어) */
    public String language() { return root.path("language").asString(DEFAULT_LANGUAGE); }
    public void language(String v) { root.put("language", v); }

    public boolean easterEggActive() { return root.path("isEasterEggActive").asBoolean(false); }
    public boolean rowanEasterEggActive() { return root.path("isRowanEasterEggActive").asBoolean(false); }
    public void easterEggActive(boolean v) { root.put("isEasterEggActive", v); }
    public void rowanEasterEggActive(boolean v) { root.put("isRowanEasterEggActive", v); }
    public boolean rowanFuryTriggered() { return root.path("rowanFuryTriggered").asBoolean(false); }
    public void rowanFuryTriggered(boolean v) { root.put("rowanFuryTriggered", v); }

    /** Gemini 컨텍스트 캐시 이름, 해시 ({narrative, status}). 브라우저가 아닌 서버가 보관한다. */
    public ObjectNode cacheNames() { return (ObjectNode) root.get("cacheNames"); }
    public ObjectNode cacheHashes() { return (ObjectNode) root.get("cacheHashes"); }

    /**
     * [5] 실패한 상태 패스(2차 패스)의 잔여 정보 조회 ({message, narrativeText, thinkingText})
     *
     * @return 실패 정보, 없으면 null
     */
    public ObjectNode pass2Failed() {
        JsonNode n = root.get("pass2Failed");
        return n instanceof ObjectNode o ? o : null;
    }
    /**
     * [6] 상태 패스 실패 정보 저장 (null 이면 JSON null 로 기록)
     */
    public void pass2Failed(ObjectNode v) {
        root.set("pass2Failed", v == null ? tools.jackson.databind.node.NullNode.getInstance() : v);
    }

    /**
     * [7] {narrative, status} 쌍 JSON 생성
     */
    public static ObjectNode pair(String narrative, String status) {
        ObjectNode p = F.objectNode();
        p.put("narrative", narrative);
        p.put("status", status);
        return p;
    }
}
