package dev.abandoned.aigame.game.session.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 턴 진행의 순수 규칙 모음 (TS useAIEngine.ts, services/geminiService.ts 이식). 스토리 프롬프트에 넣을 캐릭터 선별,
 * 대화 기록 절단, 장기 기억 검색 질의, 스토리 본문의 이스터에그 모드 전환 감지를 담당한다.
 */
public final class TurnLogic {
    private TurnLogic() {}

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final List<String> PERMANENT = List.of("rowan", "noa", "alex", "jules", "wren");
    private static final Pattern STATUS_BLOCK = Pattern.compile(
            "\\[\\s*(?:👤|⚠️|📊)?\\s*(?:CHARACTER REGISTRY|NEURAL LINK STATUS|RELATIONSHIP UPDATE)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SYSTEM_WARNING = Pattern.compile("\\[\\s*SYSTEM_WARNING:.*?\\]");
    private static final Pattern THINK = Pattern.compile("<think>[\\s\\S]*?</think>\\n?");

    public static final int HISTORY_SIZE = 12;

    // ------------------------------------------------------------------ names and status

    public static String normalizeName(String name) {
        return InitialStateFactory.normalizeName(name);
    }

    /**
     * [1] NPC 사망 상태 판정 (사망, Dead, Deceased)
     */
    public static boolean isDead(JsonNode npc) {
        String s = npc.path("status").asString("");
        return s.equals("사망") || s.equals("Dead") || s.equals("Deceased") || s.equals("死亡");
    }

    // ------------------------------------------------------------------ core data for the story prompt

    /**
     * [2] 스토리 프롬프트용 코어 데이터 선별 (프롬프트 길이 절감)
     *
     * TS getPrunedCoreData 이식. 포함 기준: 플레이어 본인, 상시 캐릭터(PERMANENT), 장면 내 NPC, 입력에서 언급된 캐릭터, 호감도 절댓값 300 초과.
     * 사망자는 입력에서 언급된 경우에만 포함한다.
     *
     * @param allData 전체 코어 데이터
     * @param input 이번 턴 사용자 입력
     */
    public static ArrayNode pruneCoreData(JsonNode allData, JsonNode status, JsonNode profile, String input) {
        List<String> present = new ArrayList<>();
        for (JsonNode n : status.path("npcs")) present.add(normalizeName(n.path("name").asString("")));
        String playerName = profile.path("name").asString("");
        ArrayNode pruned = F.arrayNode();

        for (JsonNode entry : allData) {
            String name = entry.path("name").asString("");
            String id = entry.path("id").asString("");
            String normEntry = normalizeName(name);
            String shortName = name.split(" \\(", -1)[0];

            JsonNode state = null;
            for (JsonNode n : status.path("npcs")) {
                if (id.equals(n.path("id").asString(null)) || normalizeName(n.path("name").asString("")).equals(normEntry)) { state = n; break; }
            }
            boolean dead = state != null && isDead(state);
            boolean mentioned = !input.isEmpty() && !name.isEmpty() && input.contains(shortName);

            if (!name.isEmpty() && name.contains(playerName)) { pruned.add(entry); continue; }
            if (dead) { if (mentioned) pruned.add(entry); continue; }
            if (PERMANENT.contains(id)) { pruned.add(entry); continue; }
            boolean inScene = false;
            for (String p : present) if (p.contains(normEntry) || normEntry.contains(p)) { inScene = true; break; }
            if (inScene || mentioned) { pruned.add(entry); continue; }
            for (JsonNode r : status.path("relationships")) {
                if (id.equals(r.path("targetId").asString(null)) && Math.abs(r.path("affinity").asDouble(0)) > 300) { pruned.add(entry); break; }
            }
        }
        return pruned;
    }

    // ------------------------------------------------------------------ conversation history

    /**
     * [3] 과거 스토리 정리 (본문 아래 상태 블록과 SYSTEM_WARNING 제거)
     *
     * TS cleanOldHistory 이식. 상태 블록은 스토리 본문이 아니므로 기록에 싣지 않는다.
     */
    public static String cleanOldHistory(String text) {
        String cleaned = text.strip();
        Matcher m = STATUS_BLOCK.matcher(cleaned);
        if (m.find()) cleaned = cleaned.substring(0, m.start()).strip();
        return SYSTEM_WARNING.matcher(cleaned).replaceAll("").strip();
    }

    /**
     * [4] think 블록 제거
     */
    public static String stripThink(String text) {
        return THINK.matcher(text).replaceAll("").strip();
    }

    /** 대화 기록에 쓰는 저장 메시지 1건 (역할, 본문, 사고 과정). */
    public record Turn(String role, String content, String thinking) {}

    /**
     * [5] 스토리 요청에 실을 대화 기록 생성
     *
     * 최근 {@value #HISTORY_SIZE}개 메시지만 사용하고, 모델 메시지는 상태 블록을 잘라낸다. 사고 과정은 마지막 모델 메시지에만 붙인다.
     *
     * @param turns 저장된 전체 메시지
     */
    public static ArrayNode history(List<Turn> turns) {
        List<Turn> window = turns.size() > HISTORY_SIZE ? turns.subList(turns.size() - HISTORY_SIZE, turns.size()) : turns;
        int lastModel = -1;
        for (int i = 0; i < window.size(); i++) if (window.get(i).role().equals("model")) lastModel = i;

        ArrayNode history = F.arrayNode();
        for (int i = 0; i < window.size(); i++) {
            Turn t = window.get(i);
            String text = t.content();
            if (t.role().equals("model")) {
                text = cleanOldHistory(text);
                if (i == lastModel && t.thinking() != null && !t.thinking().isEmpty()) text = "<think>\n" + t.thinking() + "\n</think>\n" + text;
            }
            ObjectNode node = F.objectNode();
            node.put("role", t.role().equals("model") ? "model" : "user");
            node.putArray("parts").addObject().put("text", text);
            history.add(node);
        }
        return history;
    }

    // ------------------------------------------------------------------ long-term memory

    /**
     * [6] 장기 기억 검색용 질의문 생성
     *
     * 저장된 기억이 "[USER] ...\n[MODEL] ..." 형태이므로 질의도 같은 접두를 맞춘다. 입력이 짧아도 직전 본문을 붙이지 않는다
     * (직전 장면과 비슷한 기억이 따라 올라오는 문제, 직전 맥락은 대화 기록이 담당).
     */
    public static String retrievalQuery(String message) {
        return "[USER] " + message.strip();
    }

    /**
     * [6-1] 장기 기억 저장용 턴 본문 생성
     *
     * 상태 블록과 SYSTEM_WARNING 은 서사가 아니므로 제외한다. 임베딩 점수를 떨어뜨리고 주입 토큰만 늘리기 때문이다.
     */
    public static String memoryTurn(String message, String content) {
        return "[USER] " + message + "\n[MODEL] " + cleanOldHistory(content);
    }

    /**
     * [7] 모든 공백 제거 (본문 비교용)
     */
    private static String squash(String text) {
        return text.replaceAll("\\s+", "");
    }

    /**
     * [8] 기억 본문이 최근 대화 기록에 이미 있는지 판정
     *
     * 기록에 남아 있는 턴을 기억으로 다시 넣으면 모델이 보는 내용만 중복된다. [MODEL] 이후 앞 60자(공백 제외)로 비교하며 20자 미만이면 false.
     */
    public static boolean isInRecentHistory(String memoryContent, List<String> historyTexts) {
        String marker = "\n[MODEL] ";
        int at = memoryContent.indexOf(marker);
        String probe = squash(at == -1 ? memoryContent : memoryContent.substring(at + marker.length()));
        probe = probe.length() > 60 ? probe.substring(0, 60) : probe;
        if (probe.length() < 20) return false;
        for (String text : historyTexts) if (squash(text).contains(probe)) return true;
        return false;
    }

    // ------------------------------------------------------------------ easter egg protocol in the story

    /**
     * [9] 이스터에그 프로토콜 문구 감지 패턴 생성 (SYSTEM OVERRIDE ... X PROTOCOL ... action)
     *
     * @param letter RW 또는 NO
     * @param action INITIATED 또는 DEACTIVATED
     */
    private static Pattern protocol(String letter, String action) {
        return Pattern.compile("SYSTEM OVERRIDE[\\s\\S]{0,20}" + letter + "\\.?X\\.?[\\s\\S]{0,20}PROTOCOL[\\s\\S]{0,20}" + action, Pattern.CASE_INSENSITIVE);
    }

    private static final Pattern ROWAN_ON = protocol("RW", "INITIATED");
    private static final Pattern NOA_ON = protocol("NO", "INITIATED");
    private static final Pattern ROWAN_OFF = protocol("RW", "DEACTIVATED");
    private static final Pattern NOA_OFF = protocol("NO", "DEACTIVATED");

    /** 스토리 본문이 이스터에그 모드에 일으킨 변경 (Rowan, Noa 각각 켜짐 또는 꺼짐). */
    public record ProtocolChange(boolean rowanOn, boolean noaOn, boolean rowanOff, boolean noaOff) {}

    /**
     * [10] 스토리 본문에서 이스터에그 모드 전환 문구 감지
     */
    public static ProtocolChange protocolChange(String narrative) {
        return new ProtocolChange(ROWAN_ON.matcher(narrative).find(), NOA_ON.matcher(narrative).find(),
                ROWAN_OFF.matcher(narrative).find(), NOA_OFF.matcher(narrative).find());
    }
}
