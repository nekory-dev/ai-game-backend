package dev.abandoned.aigame.game.session.logic;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.PromptLanguage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 호감도 임계값 도달 시 시스템 메시지(팝업)를 1회 노출하고 마일스톤을 기록. TS hooks/useEasterEgg.ts 의 마일스톤 효과 3종 이식.
 * 서버가 판정하므로 마일스톤 문구는 도달한 턴에만 서버 밖으로 나간다.
 */
@org.springframework.stereotype.Component
public final class MilestonePopups {

    public enum Source { ROWAN, NOA, ECHO }

    public record Popup(Source source, String text) {}

    /** 노출 순서대로의 팝업 목록과 새로 달성한 마일스톤 키. */
    public record Result(List<Popup> popups, List<String> newKeys) {}

    private static final Pattern ROWAN = Pattern.compile("rowan|Rowan|" + CharacterNames.JA_ROWAN, Pattern.CASE_INSENSITIVE);
    private static final Pattern NOA = Pattern.compile("noa|Noa|" + CharacterNames.JA_NOA, Pattern.CASE_INSENSITIVE);
    private static final Pattern ECHO = Pattern.compile("echo|Echo|" + CharacterNames.JA_ECHO, Pattern.CASE_INSENSITIVE);
    private static final String LAB_ALERT = "\n\n[ 📢 NOA_SYSTEM_ALERT ]";

    private final GameData data;

    public MilestonePopups(GameData data) {
        this.data = data;
    }

    /**
     * [1] 호감도 기준 신규 마일스톤 팝업 산출 (Rowan, Noa, Echo)
     *
     * 이미 달성한 키는 건너뛴다. Noa 150 구간은 스토리가 직접 트리거할 수도 있어 키를 NOA_NAME_REVEALED 로 쓴다.
     * Noa 1000 팝업은 Alex이 아니면 LAB_ALERT 이후 문구를 잘라낸다. Echo는 Alex 플레이 시에만 대상이고,
     * ECHO_1000 은 ECHO_REVEALED 달성 후에만 노출한다.
     *
     * @param relationships 현재 관계 목록
     * @param playerName 플레이어 이름 (비어 있으면 "플레이어")
     * @param seen 이미 달성한 마일스톤 키
     * @return 팝업 목록과 신규 키
     */
    public Result derive(JsonNode relationships, String playerName, List<String> seen) {
        return derive(relationships, playerName, seen, GameState.DEFAULT_LANGUAGE);
    }

    /**
     * [1-1] 게임 언어의 마일스톤 문구로 신규 마일스톤 팝업 산출
     *
     * @param lang 게임 언어 코드 (문구 파일이 없는 언어는 한국어 원본)
     */
    public Result derive(JsonNode relationships, String playerName, List<String> seen, String lang) {
        GameData texts = data.forLanguage(lang);
        List<Popup> popups = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<String> known = new ArrayList<>(seen);
        String player = playerName == null || playerName.isEmpty() ? CharacterNames.playerLabel(lang) : playerName;

        Double rowan = affinity(relationships, ROWAN);
        if (rowan != null) {
            for (Map.Entry<Integer, String> m : texts.milestoneMessages("ROWAN").entrySet()) {
                String key = "ROWAN_" + m.getKey();
                if (rowan >= m.getKey() && !known.contains(key)) {
                    popups.add(new Popup(Source.ROWAN, m.getValue()));
                    keys.add(key);
                    known.add(key);
                }
            }
        }

        Double noa = affinity(relationships, NOA);
        if (noa != null) {
            SortedMap<Integer, String> messages = texts.milestoneMessages("NOA");
            for (Map.Entry<Integer, String> m : messages.entrySet()) {
                // 첫 임계값은 이름 공개로, 스토리가 단독으로 트리거할 수도 있음
                String key = m.getKey() == 150 ? "NOA_NAME_REVEALED" : "NOA_" + m.getKey();
                if (noa >= m.getKey() && !known.contains(key)) {
                    String text = CharacterNames.replaceAlex(m.getValue(), player);
                    if (m.getKey() == 1000 && !CharacterNames.isAlex(playerName)) text = text.split(Pattern.quote(LAB_ALERT), -1)[0];
                    popups.add(new Popup(Source.NOA, text));
                    keys.add(key);
                    known.add(key);
                }
            }
        }

        // Echo 이야기는 Alex 전용
        Double echo = CharacterNames.isAlex(playerName) ? affinity(relationships, ECHO) : null;
        if (echo != null) {
            for (Map.Entry<Integer, String> m : texts.milestoneMessages("ECHO").entrySet()) {
                String key = "ECHO_" + m.getKey();
                if (echo >= m.getKey() && !known.contains(key)) {
                    if (m.getKey() == 1000 && !known.contains("ECHO_REVEALED")) continue;   // 진실 공개 이후에만
                    popups.add(new Popup(Source.ECHO, CharacterNames.replaceAlex(m.getValue(), player)));
                    keys.add(key);
                    known.add(key);
                }
            }
        }
        return new Result(popups, keys);
    }

    /**
     * [2] 관계 목록에서 이름 패턴과 일치하는 첫 대상의 호감도 조회
     *
     * @return 호감도, 대상이 없거나 목록이 배열이 아니면 null
     */
    private static Double affinity(JsonNode relationships, Pattern name) {
        if (relationships == null || !relationships.isArray()) return null;
        for (JsonNode r : relationships) {
            if (name.matcher(r.path("targetName").asString("")).find()) return r.path("affinity").asDouble(0);
        }
        return null;
    }
}
