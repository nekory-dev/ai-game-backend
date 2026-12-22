package dev.abandoned.aigame.game.session.logic;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.view.StatusText;
import dev.abandoned.aigame.view.TextRedactor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 서사 패스에 싣을 NPC 기억 선택: 서사를 쓰기 전에 알 수 있는 정보만으로 이번 장면에 나올 만한 인물을 고른다.
 * 선택 기준은 직전 장면의 NPC, 이번 입력에서 이름이 언급된 NPC, 호감도 절댓값 300 초과 NPC 이며 사망한 인물은 제외한다.
 */
public final class NpcMemoryNotes {
    /** 한 턴에 싣는 최대 인물 수 */
    static final int MAX_NOTES = 8;
    /** 기억 한 건의 최대 글자 수 (넘으면 잘라 말줄임) */
    static final int MAX_ENTRY_CHARS = 400;
    /** 호감도 절댓값이 이 값을 넘으면 장면과 무관하게 포함 */
    static final double AFFINITY_THRESHOLD = 300;
    private static final Pattern ECHO_NAME = Pattern.compile("(?:(?<![가-힣A-Za-z])(?:Echo|Echo|ECHO|echo)(?![A-Za-z])|" + CharacterNames.JA_ECHO + ")");

    private NpcMemoryNotes() {}

    /** 서사 프롬프트에 들어갈 인물 기억 1건 */
    public record Note(String name, String memory) {}

    private record Candidate(int rank, int order, Note note) {}

    /**
     * [1] 이번 턴 서사에 실을 인물 기억 선택
     *
     * 우선순위는 직전 장면, 입력 언급, 호감도 순이고 같은 순위에서는 저장 순서를 따른다. 한 글자 이름은 일반 단어와 겹쳐
     * 입력 언급으로는 판정하지 않는다 (장면과 호감도 기준으로는 포함). 플레이어 본인, 사망자, 아직 공개되지 않은 Noa와 Echo는 제외한다.
     *
     * @param status 이번 턴 이전의 상태 (직전 장면 npcs 와 npcMemory 를 담고 있어야 함)
     * @param playerName 플레이어 이름
     * @param seenMilestones 달성한 마일스톤 키 (Noa 이름 공개, Echo 공개 여부 판정)
     * @param input 플레이어가 입력한 원문 (시스템이 덧붙인 문구 제외)
     * @return 최대 {@value #MAX_NOTES} 건, 기억이 없으면 빈 목록
     */
    public static List<Note> select(JsonNode status, String playerName, List<String> seenMilestones, String input) {
        JsonNode memory = status.path("npcMemory");
        if (!memory.isObject() || memory.isEmpty()) return List.of();

        Set<String> scene = new HashSet<>();
        for (JsonNode n : status.path("npcs")) scene.add(TurnLogic.normalizeName(n.path("name").asString("")));
        Set<String> close = new HashSet<>();
        for (JsonNode r : status.path("relationships")) {
            if (Math.abs(r.path("affinity").asDouble(0)) > AFFINITY_THRESHOLD) close.add(TurnLogic.normalizeName(r.path("targetName").asString("")));
        }
        Set<String> dead = new HashSet<>();
        for (String list : List.of("npcs", "allEncounteredNPCs")) {
            for (JsonNode n : status.path(list)) {
                if (StatusText.isDead(n.path("status").asString("")) || n.path("dead").asBoolean(false)) dead.add(TurnLogic.normalizeName(n.path("name").asString("")));
            }
        }
        String player = TurnLogic.normalizeName(playerName == null ? "" : playerName);
        String squashed = input == null ? "" : input.replaceAll("\\s", "").toLowerCase(Locale.ROOT);

        List<Candidate> found = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        int order = 0;
        for (Map.Entry<String, JsonNode> e : memory.properties()) {
            String key = e.getKey();
            String norm = TurnLogic.normalizeName(key);
            int at = order++;
            if (norm.isEmpty() || norm.equals(player) || dead.contains(norm) || !taken.add(norm)) continue;
            if (hiddenYet(key, seenMilestones)) continue;
            String text = e.getValue().asString("").strip();
            if (text.isEmpty()) continue;

            int rank;
            if (scene.contains(norm)) rank = 0;
            else if (norm.length() >= 2 && squashed.contains(norm.toLowerCase(Locale.ROOT))) rank = 1;
            else if (close.contains(norm)) rank = 2;
            else continue;
            String shown = text.length() > MAX_ENTRY_CHARS ? text.substring(0, MAX_ENTRY_CHARS) + "…" : text;
            found.add(new Candidate(rank, at, new Note(key, shown)));
        }
        found.sort((a, b) -> a.rank() != b.rank() ? Integer.compare(a.rank(), b.rank()) : Integer.compare(a.order(), b.order()));
        List<Note> out = new ArrayList<>();
        for (Candidate c : found) {
            if (out.size() == MAX_NOTES) break;
            out.add(c.note());
        }
        return out;
    }

    /** [2] 아직 공개되지 않은 Noa와 Echo의 기억인지 판정 (공개 전에는 서사 프롬프트에 싣지 않는다) */
    private static boolean hiddenYet(String key, List<String> seen) {
        if (TextRedactor.isNoaName(key)) return !seen.contains("NOA_NAME_REVEALED");
        if (ECHO_NAME.matcher(key).find()) return !seen.contains("ECHO_REVEALED");
        return false;
    }
}
