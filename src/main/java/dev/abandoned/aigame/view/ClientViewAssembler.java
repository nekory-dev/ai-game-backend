package dev.abandoned.aigame.view;

import dev.abandoned.aigame.game.CharacterNames;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * 실제 게임 상태를 플레이어에게 보여줄 형태로 변환. 원본 상태는 수정하지 않고 모든 메서드가 복사본을 반환.
 *
 * 잠긴 필드는 "???" (프론트엔드가 글리치 효과로 표시), 숨겨진 캐릭터의 id 는 불투명 id, 아직 존재하지 않는 캐릭터 (Echo) 의
 * 항목은 제외, 자유 텍스트는 {@link TextRedactor} 를 거침. 마스킹은 저장이 아닌 조회 시점에 수행하므로 잠금 해제 후
 * 다음 조회부터 실제 값이 보임.
 */
public final class ClientViewAssembler {
    private ClientViewAssembler() {}

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final String HIDDEN = "???";
    /** 숨겨진 캐릭터를 나타내는 모든 객체에 붙는 표식 (잠금 해제 단계와 무관). 클라이언트는 이름이 아닌 이 표식으로 식별. */
    public static final String MARKER = "hiddenChar";
    /** Alex의 relation 에 Noa가 언급되는 문구 ("…, Noa의 천생연분"). 완전히 공개되기 전에는 이 문구 전체를 하나의 토큰으로 치환해 노이즈로 렌더링. */
    static final String NOA_RELATION_PHRASE = "Noa의 천생연분";
    /** 게임 언어별 같은 문구 (영어 설정 파일). 한국어 문구와 똑같이 토큰으로 치환한다. */
    static final List<String> NOA_RELATION_PHRASES = List.of(NOA_RELATION_PHRASE, "Noa's soulmate", "ノアの運命の相手");
    public static final String NOA_RELATION_TOKEN = "{{NOA_RELATION}}";
    /** Noa의 코드네임은 항상 공개. 이름이 잠긴 동안 구조화된 이름 필드의 마스킹 값을 대체. */
    public static final String CODENAME = "N0-A";

    /** [1] 코드네임 표시 여부 판정: 이름이 잠겨 있고 Rowan 이스터에그 중이 아닐 때 (이스터에그 중에는 기존 마스킹 유지) */
    public static boolean codenameVisible(GateState s) {
        return !GateRules.noaNameUnlocked(s) && !s.rowanEggActive();
    }
    private static final Pattern ECHO_NAME = Pattern.compile("(?:(?<![가-힣A-Za-z])(?:Echo|Echo|ECHO|echo)(?![A-Za-z])|" + CharacterNames.JA_ECHO + ")");

    /**
     * [2] 플레이어에게 보여줄 GameStatus 생성
     *
     * NPC 목록, 관계, npcMemory, 코어 데이터를 각각 변환한 뒤 모든 문자열을 마스킹. 코드네임 표시는 마스킹 이후에 적용.
     *
     * @param real 실제 상태 (JSON 객체여야 함)
     * @throws IllegalArgumentException real 이 JSON 객체가 아닐 때 발생
     */
    public static ObjectNode status(JsonNode real, GateState s) {
        if (!(real instanceof ObjectNode)) throw new IllegalArgumentException("status must be a JSON object");
        ObjectNode out = (ObjectNode) real.deepCopy();
        for (String key : List.of("npcs", "allEncounteredNPCs")) {
            JsonNode list = out.get(key);
            if (list != null && list.isArray()) out.set(key, npcList(list, s));
        }
        JsonNode relationships = out.get("relationships");
        if (relationships != null && relationships.isArray()) out.set("relationships", relationshipList(relationships, s));
        JsonNode memory = out.get("npcMemory");
        if (memory != null && memory.isObject()) out.set("npcMemory", npcMemory(memory, s));
        JsonNode core = out.get("liveCoreData");
        if (core != null && core.isArray()) out.set("liveCoreData", coreData(core, s));
        redactStrings(out, s);
        if (codenameVisible(s)) {
            for (String key : List.of("npcs", "allEncounteredNPCs", "liveCoreData")) showCodename(out.get(key), "name");
            showCodename(out.get("relationships"), "targetName");
        }
        return out;
    }

    /** [3] 표식이 붙은 항목의 이름 필드를 코드네임으로 교체 (텍스트 마스킹 이후에 실행해야 코드네임이 토큰으로 바뀌지 않음) */
    private static void showCodename(JsonNode list, String nameField) {
        if (list == null || !list.isArray()) return;
        for (JsonNode e : list) if (e instanceof ObjectNode o && o.path(MARKER).asBoolean(false)) o.put(nameField, CODENAME);
    }

    /**
     * [4] 플레이어에게 보여줄 코어 캐릭터 데이터베이스 생성 (로어 엔드포인트에서도 사용)
     *
     * Echo는 노출 전에는 제외, 정체 공개 전에는 hiddenBackground 제거. Noa는 표식을 붙이고 잠금 단계별로 필드를 가림.
     */
    public static ArrayNode coreData(JsonNode real, GateState s) {
        ArrayNode result = F.arrayNode();
        for (JsonNode e : real) {
            if (!(e instanceof ObjectNode entry)) { result.add(e); continue; }
            ObjectNode copy = entry.deepCopy();
            String id = text(copy.get("id"));
            copy.put("dead", StatusText.isDead(text(copy.get("status"))));
            if (id.equals("echo") || ECHO_NAME.matcher(text(copy.get("name"))).find()) {
                if (!GateRules.echoVisible(s)) continue;
                if (!GateRules.echoRevealed(s)) copy.remove("hiddenBackground");
            } else if (id.equals("noa") || TextRedactor.isNoaName(text(copy.get("name")))) {
                copy.put(MARKER, true);
                hideNoaCoreEntry(copy, s);
            }
            result.add(copy);
        }
        if (!GateRules.noaFullUnlocked(s)) tokenizeRelationPhrase(result);
        redactStrings(result, s);
        if (codenameVisible(s)) showCodename(result, "name");
        return result;
    }

    /** 자유 텍스트 (본문, 상태 블록, thinking, 로그) 마스킹. TextRedactor 로 위임. */
    public static String text(String real, GateState s) {
        return TextRedactor.redact(real, s);
    }

    /** 구조화된 블록 등 임의 JSON 트리의 문자열 값을 마스킹 (제자리 수정) */
    public static void redactTree(JsonNode node, GateState s) {
        redactStrings(node, s);
    }

    // ------------------------------------------------------------------ lists

    /** [5] NPC 목록 변환: Echo는 노출 전 제외, Noa는 이름 잠금 시 신원 가림, 능력치 잠금 시 나이/성별/티어/특기 가림 */
    private static ArrayNode npcList(JsonNode list, GateState s) {
        ArrayNode result = F.arrayNode();
        for (JsonNode e : list) {
            if (!(e instanceof ObjectNode npc)) { result.add(e); continue; }
            ObjectNode copy = npc.deepCopy();
            copy.put("dead", StatusText.isDead(text(copy.get("status"))));   // 실제 상태 문자열 기준 (마스킹 이전)
            if (isEcho(copy)) {
                if (!GateRules.echoVisible(s)) continue;
            } else if (isNoa(copy)) {
                copy.put(MARKER, true);
                if (!GateRules.noaNameUnlocked(s)) hideNoaIdentity(copy, "name", s);
                if (!GateRules.noaStatsUnlocked(s)) hideFields(copy, "age", "gender", "tier", "specialty");
            }
            result.add(copy);
        }
        return result;
    }

    /** [6] 관계 목록 변환: Echo는 노출 전 제외, Noa는 이름 잠금 시 이름/id 가림, 능력치 잠금 시 호감도를 0 으로 가림 */
    private static ArrayNode relationshipList(JsonNode list, GateState s) {
        ArrayNode result = F.arrayNode();
        for (JsonNode e : list) {
            if (!(e instanceof ObjectNode rel)) { result.add(e); continue; }
            ObjectNode copy = rel.deepCopy();
            String id = text(copy.get("targetId"));
            String name = text(copy.get("targetName"));
            if (id.equals("echo") || ECHO_NAME.matcher(name).find()) {
                if (!GateRules.echoVisible(s)) continue;
            } else if (id.equals("noa") || TextRedactor.isNoaName(name)) {
                copy.put(MARKER, true);
                if (!GateRules.noaNameUnlocked(s)) {
                    copy.put("targetName", HIDDEN);
                    copy.put("targetId", OpaqueIds.of(s.salt(), "noa"));
                    copy.put("locked", true);
                }
                if (!GateRules.noaStatsUnlocked(s)) {
                    copy.put("affinity", 0);
                    copy.put("locked", true);
                }
            }
            result.add(copy);
        }
        return result;
    }

    /** [7] npcMemory 키 변환 (캐릭터 이름 대 기억 맵): Echo는 노출 전 제외, 잠긴 Noa의 키도 이름이 드러나지 않게 코드네임 또는 불투명 id 로 교체 */
    private static ObjectNode npcMemory(JsonNode memory, GateState s) {
        ObjectNode result = F.objectNode();
        for (Map.Entry<String, JsonNode> e : memory.properties()) {
            String key = e.getKey();
            if (ECHO_NAME.matcher(key).find() && !GateRules.echoVisible(s)) continue;
            boolean noa = key.equals("noa") || TextRedactor.isNoaName(key);
            result.set(noa && !GateRules.noaNameUnlocked(s) ? (codenameVisible(s) ? CODENAME : OpaqueIds.of(s.salt(), "noa")) : key, e.getValue());
        }
        return result;
    }

    // ------------------------------------------------------------------ Noa

    /** [8] NPC 항목이 Noa인지 판정 (id 또는 이름 기준) */
    private static boolean isNoa(ObjectNode npc) {
        return text(npc.get("id")).equals("noa") || TextRedactor.isNoaName(text(npc.get("name")));
    }

    /** [9] NPC 항목이 Echo인지 판정 (id 또는 이름 기준) */
    private static boolean isEcho(ObjectNode npc) {
        return text(npc.get("id")).equals("echo") || ECHO_NAME.matcher(text(npc.get("name"))).find();
    }

    /** [10] Noa 신원 가림: 이름은 "???", id 는 불투명 id, locked 표시 */
    private static void hideNoaIdentity(ObjectNode entry, String nameField, GateState s) {
        entry.put(nameField, HIDDEN);
        entry.put("id", OpaqueIds.of(s.salt(), "noa"));
        entry.put("locked", true);
    }

    /**
     * [11] Noa 코어 항목의 잠금 단계별 필드 가림
     *
     * 어느 호감도에서 어느 필드가 열리는지는 캐릭터 매뉴얼 (NPCManual.tsx) 을 따름.
     */
    private static void hideNoaCoreEntry(ObjectNode e, GateState s) {
        if (!GateRules.noaNameUnlocked(s)) {
            hideNoaIdentity(e, "name", s);
            hideFields(e, "title", "callSign");
        }
        if (!GateRules.noaStatsUnlocked(s)) hideFields(e, "age", "gender", "tier");
        if (!GateRules.noaPersonalityUnlocked(s)) hideFields(e, "appearance", "personality");
        if (!GateRules.noaJobGearUnlocked(s)) hideFields(e, "job", "gear");
        if (!GateRules.noaOriginUnlocked(s)) hideFields(e, "origin", "background");
        if (!GateRules.noaFullUnlocked(s)) {
            hideFields(e, "relation");
            // 900 이상 1000 미만에서는 배경의 첫 문단만 공개
            if (GateRules.noaOriginUnlocked(s) && e.has("background")) {
                e.put("background", text(e.get("background")).split("\n\n", 2)[0]);
            }
        }
    }

    private static boolean hasRelationPhrase(String text) {
        for (String phrase : NOA_RELATION_PHRASES) if (text.contains(phrase)) return true;
        return false;
    }

    private static String replaceRelationPhrase(String text) {
        for (String phrase : NOA_RELATION_PHRASES) text = text.replace(phrase, NOA_RELATION_TOKEN);
        return text;
    }

    /** [12] 트리 전체에서 NOA_RELATION_PHRASE 를 NOA_RELATION_TOKEN 으로 치환 (재귀, 객체와 배열의 문자열 값 대상) */
    private static void tokenizeRelationPhrase(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            for (Map.Entry<String, JsonNode> e : new ArrayList<>(obj.properties())) {
                if (e.getValue().isString() && hasRelationPhrase(e.getValue().stringValue())) {
                    obj.put(e.getKey(), replaceRelationPhrase(e.getValue().stringValue()));
                } else {
                    tokenizeRelationPhrase(e.getValue());
                }
            }
        } else if (node instanceof ArrayNode arr) {
            for (int i = 0; i < arr.size(); i++) {
                JsonNode v = arr.get(i);
                if (v.isString() && hasRelationPhrase(v.stringValue())) {
                    arr.set(i, StringNode.valueOf(replaceRelationPhrase(v.stringValue())));
                } else {
                    tokenizeRelationPhrase(v);
                }
            }
        }
    }

    /** [13] 지정한 필드가 있으면 값을 "???" 로 교체 */
    private static void hideFields(ObjectNode node, String... fields) {
        for (String f : fields) if (node.has(f)) node.put(f, HIDDEN);
    }

    // ------------------------------------------------------------------ strings

    /** [14] 트리 안의 모든 문자열 값을 TextRedactor 로 마스킹 (재귀, 키는 건드리지 않음) */
    private static void redactStrings(JsonNode node, GateState s) {
        if (node instanceof ObjectNode obj) {
            for (Map.Entry<String, JsonNode> e : new ArrayList<>(obj.properties())) {
                JsonNode v = e.getValue();
                if (v.isString()) {
                    String redacted = TextRedactor.redact(v.stringValue(), s);
                    if (!redacted.equals(v.stringValue())) obj.put(e.getKey(), redacted);
                } else {
                    redactStrings(v, s);
                }
            }
        } else if (node instanceof ArrayNode arr) {
            for (int i = 0; i < arr.size(); i++) {
                JsonNode v = arr.get(i);
                if (v.isString()) {
                    String redacted = TextRedactor.redact(v.stringValue(), s);
                    if (!redacted.equals(v.stringValue())) arr.set(i, StringNode.valueOf(redacted));
                } else {
                    redactStrings(v, s);
                }
            }
        }
    }

    /** [15] JSON 노드를 문자열로 변환 (null 이나 문자열이 아니면 빈 문자열) */
    private static String text(JsonNode n) {
        return n != null && n.isString() ? n.stringValue() : "";
    }
}
