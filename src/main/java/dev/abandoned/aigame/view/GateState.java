package dev.abandoned.aigame.view;

import dev.abandoned.aigame.game.CharacterNames;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 잠금 해제 규칙이 참조하는 상태: 캐릭터별 호감도, 지금까지의 마일스톤, 플레이어, 이스터에그 모드.
 * {@code salt} 는 숨겨진 캐릭터의 불투명 id 를 게임 세션마다 다르게 만듦.
 */
public record GateState(String playerName, Map<String, Double> affinity, Set<String> milestones,
                        boolean rowanEggActive, boolean noaEggActive, String salt) {

    private static final Pattern NOA = Pattern.compile("noa|Noa|" + CharacterNames.JA_NOA, Pattern.CASE_INSENSITIVE);
    private static final Pattern ROWAN = Pattern.compile("rowan|Rowan|" + CharacterNames.JA_ROWAN, Pattern.CASE_INSENSITIVE);
    private static final Pattern ECHO = Pattern.compile("echo|Echo|" + CharacterNames.JA_ECHO, Pattern.CASE_INSENSITIVE);

    /** 컴팩트 생성자: 맵과 집합을 불변 복사본으로 고정 */
    public GateState {
        affinity = Map.copyOf(affinity);
        milestones = Set.copyOf(milestones);
    }

    /**
     * [1] 상태 JSON 의 relationships 에서 호감도 수집
     *
     * targetId 로 매칭, 없으면 이름으로 매칭 (클라이언트와 동일). 숫자 affinity 가 있는 항목만 반영.
     *
     * @param status 게임 상태 (null 허용)
     */
    public static GateState from(JsonNode status, Collection<String> milestones, String playerName,
                                 boolean rowanEggActive, boolean noaEggActive, String salt) {
        Map<String, Double> affinity = new HashMap<>();
        JsonNode relationships = status == null ? null : status.get("relationships");
        if (relationships != null && relationships.isArray()) {
            for (JsonNode r : relationships) {
                String id = text(r.get("targetId"));
                String name = text(r.get("targetName"));
                String key = !id.isEmpty() ? id : NOA.matcher(name).find() ? "noa"
                        : ROWAN.matcher(name).find() ? "rowan" : ECHO.matcher(name).find() ? "echo" : name;
                JsonNode a = r.get("affinity");
                if (a != null && a.isNumber()) affinity.put(key, a.doubleValue());
            }
        }
        return new GateState(playerName == null ? "" : playerName, affinity, Set.copyOf(milestones), rowanEggActive, noaEggActive, salt);
    }

    private static final tools.jackson.databind.json.JsonMapper MAPPER = tools.jackson.databind.json.JsonMapper.builder().build();

    /**
     * [2] 메시지와 함께 보관할 압축 스냅샷 생성
     *
     * 잠금 규칙이 읽는 값만 담음: 플레이어, 핵심 3인 (noa, rowan, echo) 호감도, 마일스톤, 이스터에그 모드.
     *
     * @return JSON 문자열
     */
    public String snapshot() {
        tools.jackson.databind.node.ObjectNode n = MAPPER.createObjectNode();
        n.put("p", playerName);
        tools.jackson.databind.node.ObjectNode a = n.putObject("a");
        for (String id : java.util.List.of("noa", "rowan", "echo")) if (affinity.containsKey(id)) a.put(id, affinity.get(id));
        tools.jackson.databind.node.ArrayNode m = n.putArray("m");
        milestones.stream().sorted().forEach(m::add);
        n.put("me", rowanEggActive);
        n.put("re", noaEggActive);
        return n.toString();
    }

    /**
     * [3] 스냅샷 복원 ({@link #snapshot()} 의 역변환)
     *
     * salt 는 현재 세션 값을 사용해야 불투명 id 가 현재 화면과 일치.
     */
    public static GateState fromSnapshot(String json, String salt) {
        JsonNode n = MAPPER.readTree(json);
        Map<String, Double> affinity = new HashMap<>();
        n.path("a").properties().forEach(e -> affinity.put(e.getKey(), e.getValue().asDouble()));
        Set<String> milestones = new java.util.HashSet<>();
        n.path("m").forEach(x -> milestones.add(x.asString()));
        return new GateState(n.path("p").asString(""), affinity, milestones, n.path("me").asBoolean(false), n.path("re").asBoolean(false), salt);
    }

    /** [4] 캐릭터 호감도 조회 (기록이 없으면 0) */
    public double affinityOf(String id) {
        return affinity.getOrDefault(id, 0.0);
    }

    public boolean has(String milestone) {
        return milestones.contains(milestone);
    }

    /** [5] 플레이어가 Noa 본인인지 판정 (본인에게는 Noa의 비밀을 숨기지 않음) */
    public boolean playerIsNoa() {
        return CharacterNames.is(playerName, "noa");
    }

    private static String text(JsonNode n) {
        return n != null && n.isString() ? n.stringValue() : "";
    }
}
