package dev.abandoned.aigame.game.session.logic;

import dev.abandoned.aigame.common.KoreanJosa;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.PromptLanguage;
import dev.abandoned.aigame.game.StoryTexts;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 이스터에그 모드, Victor 사망 후 Rowan 승격, 호감도 1000 Noa 고백에 따른 코어 캐릭터 DB 변경.
 * TS utils/easterEggLogic.ts applyEasterEggLoreChanges 이식. 스토리 프롬프트와 캐릭터 매뉴얼이 결과를 함께 사용한다.
 */
@org.springframework.stereotype.Component
public final class EasterEggLoreService {

    public enum Mode { DEFAULT, NOA, ROWAN }

    private static final Pattern ROWAN = Pattern.compile("rowan|Rowan|" + CharacterNames.JA_ROWAN, Pattern.CASE_INSENSITIVE);
    private static final Pattern NOA = Pattern.compile("noa|Noa|" + CharacterNames.JA_NOA, Pattern.CASE_INSENSITIVE);

    private final GameData data;
    private final StoryTexts story;

    /** 서비스를 직접 만드는 테스트용 (한국어 문구) */
    public EasterEggLoreService(GameData data) {
        this(data, StoryTexts.standalone(data));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public EasterEggLoreService(GameData data, StoryTexts story) {
        this.data = data;
        this.story = story;
    }

    /**
     * [1] 이스터에그 모드와 관계 상태에 맞춰 코어 캐릭터 데이터 변환
     *
     * 원본은 수정하지 않고 복사본을 반환한다. Rowan 로어는 ROWAN 모드이거나 (Victor 사망 + Rowan 호감도 300 이상 + 1000 미만) 일 때 적용.
     * Noa 로어는 NOA 모드이거나 Noa 호감도 1000 이상일 때 적용. 추가 문구는 마커 확인 후 1회만 붙인다.
     *
     * @param baseCoreData 기본 코어 데이터
     * @param relationships 현재 관계 목록 (호감도 조회용)
     * @param seenMilestones 달성한 마일스톤 (ROWAN_LOVER_DECEASED 확인)
     * @return 변환된 코어 데이터 복사본
     */
    public ArrayNode apply(ArrayNode baseCoreData, Mode mode, JsonNode relationships, JsonNode profile, List<String> seenMilestones) {
        return apply(baseCoreData, mode, relationships, profile, seenMilestones, PromptLanguage.DEFAULT);
    }

    /**
     * [1-1] 코어 캐릭터 데이터 변환 (문구를 게임 언어로 작성)
     *
     * @param lang 게임 언어 코드 (한국어면 기존 문구)
     */
    public ArrayNode apply(ArrayNode baseCoreData, Mode mode, JsonNode relationships, JsonNode profile, List<String> seenMilestones, String lang) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(lang)) {
            return applyIn(baseCoreData, mode, relationships, profile, seenMilestones);
        }
    }

    private ArrayNode applyIn(ArrayNode baseCoreData, Mode mode, JsonNode relationships, JsonNode profile, List<String> seenMilestones) {
        ArrayNode core = baseCoreData.deepCopy();
        String playerName = profile.path("name").asString("");
        String shown = story.shownName(playerName, profile);   // 문구에 보일 이름 (영어 게임은 영문 이름)
        Pattern mistressWithNote = Pattern.compile(Pattern.quote(story.get("story.rowan_mistress_phrase")) + "\\(.*?\\)");
        boolean female = GenderText.isFemale(profile.path("gender").asString(""));

        double rowanAffinity = affinityOf(relationships, ROWAN);
        boolean victorDead = seenMilestones.contains("ROWAN_LOVER_DECEASED");
        boolean rowanPromoted = victorDead && rowanAffinity >= 300;
        boolean applyRowanLore = mode == Mode.ROWAN || (rowanPromoted && rowanAffinity < 1000);

        if (applyRowanLore) {
            if (mode == Mode.ROWAN && !CharacterNames.is(playerName, "noa")) {
                int noa = indexOfId(core, "noa");
                if (noa != -1) {
                    String genderTerm = female ? story.get("story.term_female") : story.get("story.term_male");
                    ((ObjectNode) core.get(noa)).put("background", replaceFirst(data.forLanguage(PromptLanguage.current()).rowanWarningText(), story.get("story.rowan_warning_from"), story.get("story.rowan_warning_to").replace("{term}", genderTerm)));
                }
            }

            int rowanIndex = indexOfId(core, "rowan");
            int playerIndex = playerIndex(core, playerName);

            if (rowanIndex != -1 && rowanPromoted) {
                ObjectNode rowan = (ObjectNode) core.get(rowanIndex);
                rowan.put("job", story.get("story.rowan_director"));
                rowan.put("tier", "53");

                String[] parts = rowan.path("background").asString("").split("\n\n", -1);
                if (parts.length >= 2) {
                    String originalBackground = rowan.path("background").asString("");
                    if (rowanAffinity >= 1000) {
                        parts[1] = KoreanJosa.resolve(story.get("story.rowan_promoted_owner").replace("{name}", shown));
                        String genderTerm = female ? story.get("story.term_female") : story.get("story.term_male");
                        String obsession = "\n\n" + KoreanJosa.resolve(story.get("story.rowan_override_complete").replace("{name}", shown).replace("{term}", genderTerm));
                        if (!originalBackground.contains("SYSTEM_OVERRIDE_COMPLETE")) {
                            parts = Arrays.copyOf(parts, parts.length + 1);
                            parts[parts.length - 1] = obsession;
                        }
                    } else if (rowanAffinity >= 300) {
                        parts[1] = KoreanJosa.resolve(story.get("story.rowan_promoted_lover").replace("{name}", shown));
                    }
                    rowan.put("background", String.join("\n\n", parts));
                }

                String playerRole = "";
                String rowanRole = "";
                if (rowanAffinity >= 1000) { playerRole = story.get("story.role_owner"); rowanRole = KoreanJosa.resolve(story.get("story.role_owner_of").replace("{name}", shown)); }
                else if (rowanAffinity >= 900) { playerRole = story.get("story.role_half"); rowanRole = KoreanJosa.resolve(story.get("story.role_half_of").replace("{name}", shown)); }
                else if (rowanAffinity >= 700) { playerRole = story.get("story.role_lover"); rowanRole = KoreanJosa.resolve(story.get("story.role_lover_of").replace("{name}", shown)); }
                else if (rowanAffinity >= 300) { playerRole = female ? story.get("story.role_woman") : story.get("story.role_man"); rowanRole = KoreanJosa.resolve(story.get("story.role_woman_of").replace("{name}", shown)); }

                if (playerIndex != -1 && !playerRole.isEmpty()) {
                    ObjectNode player = (ObjectNode) core.get(playerIndex);
                    String currentRel = player.path("relation").asString("");
                    String[] segments = currentRel.split(",", -1);
                    boolean foundRowan = false;
                    for (int i = 0; i < segments.length; i++) {
                        segments[i] = segments[i].strip();
                        if (ROWAN.matcher(segments[i]).find()) { foundRowan = true; segments[i] = playerRole; }
                    }
                    if (foundRowan) player.put("relation", String.join(", ", segments));
                    else player.put("relation", currentRel.isEmpty() ? playerRole : currentRel + ", " + playerRole);
                }

                if (!rowanRole.isEmpty()) {
                    String currentRowanRel = rowan.path("relation").asString("");
                    currentRowanRel = mistressWithNote.matcher(currentRowanRel).replaceAll("");
                    currentRowanRel = replaceFirst(currentRowanRel, story.get("story.rowan_mistress_phrase"), "");
                    currentRowanRel = replaceFirst(currentRowanRel, ", ,", ",").strip();
                    if (currentRowanRel.startsWith(",")) currentRowanRel = currentRowanRel.substring(1).strip();
                    if (currentRowanRel.endsWith(",")) currentRowanRel = currentRowanRel.substring(0, currentRowanRel.length() - 1).strip();

                    String[] segments = Arrays.stream(currentRowanRel.split(",", -1)).map(String::strip).filter(s -> !s.isEmpty()).toArray(String[]::new);
                    boolean foundPlayer = false;
                    for (int i = 0; i < segments.length; i++) {
                        String s = segments[i];
                        if (s.contains(playerName) || s.contains(shown)) { foundPlayer = true; segments[i] = rowanRole; }
                        else if (CharacterNames.isAlex(playerName) && (s.contains(CharacterNames.nameOf("alex", PromptLanguage.current())) || s.contains(story.get("story.protagonist_word")))) { foundPlayer = true; segments[i] = rowanRole; }
                        else if (s.contains(story.get("story.protagonist_word"))) { foundPlayer = true; segments[i] = rowanRole; }
                    }
                    if (foundPlayer) rowan.put("relation", String.join(", ", segments));
                    else rowan.put("relation", currentRowanRel.isEmpty() ? rowanRole : currentRowanRel + ", " + rowanRole);
                }
            }

            // Rowan의 집착이 엘리제, 카일라에게도 번짐
            if (mode == Mode.ROWAN || rowanAffinity >= 1000) {
                appendOnce(core, "wren", "ROWAN'S MESSAGE",
                        "\n\n<span style=\"color:red; font-weight:bold;\">" + story.get("story.rowan_message_wren") + "</span>");
                appendOnce(core, "jules", "ROWAN'S MESSAGE",
                        "\n\n<span style=\"color:red; font-weight:bold;\">" + story.get("story.rowan_message_jules") + "</span>");
            }
        }

        double noaAffinity = affinityOf(relationships, NOA);
        if (mode == Mode.NOA || noaAffinity >= 1000) {
            int noa = indexOfId(core, "noa");
            if (noa != -1) {
                ObjectNode r = (ObjectNode) core.get(noa);
                r.put("job", story.get("story.noa_job"));
                r.put("relation", story.get("story.noa_relation"));
                String special = "\n\n" + KoreanJosa.resolve(story.get("story.noa_love_protocol").replace("{name}", shown));
                if (!r.path("background").asString("").contains("LOVE_PROTOCOL_INITIATED")) r.put("background", r.path("background").asString("") + special);
            }
        }
        return core;
    }

    /**
     * [2] 캐릭터 배경에 문구 1회만 추가 (marker 가 이미 있으면 생략)
     */
    private static void appendOnce(ArrayNode core, String id, String marker, String comment) {
        int i = indexOfId(core, id);
        if (i == -1) return;
        ObjectNode e = (ObjectNode) core.get(i);
        String background = e.path("background").asString("");
        if (!background.contains(marker)) e.put("background", background + comment);
    }

    /**
     * [3] 코어 데이터에서 플레이어 항목 위치 탐색
     *
     * 판정 순서: id 가 player, 이름 매핑 id 일치, 이름 일치, 이름 포함 (Rowan 제외).
     *
     * @return 인덱스, 없으면 -1
     */
    private int playerIndex(ArrayNode core, String playerName) {
        String mapped = CharacterNames.idOf(playerName);
        for (int i = 0; i < core.size(); i++) {
            JsonNode c = core.get(i);
            String id = c.path("id").asString("");
            String name = c.path("name").asString("");
            if (id.equals("player")
                    || (mapped != null && !mapped.isEmpty() && id.equals(mapped))
                    || name.equals(playerName)
                    || (name.contains(playerName) && !id.equals("rowan"))) return i;
        }
        return -1;
    }

    /**
     * [4] ID 로 코어 데이터 위치 탐색
     *
     * @return 인덱스, 없으면 -1
     */
    private static int indexOfId(ArrayNode core, String id) {
        for (int i = 0; i < core.size(); i++) if (id.equals(core.get(i).path("id").asString(""))) return i;
        return -1;
    }

    /**
     * [5] 관계 목록에서 이름 패턴과 일치하는 첫 대상의 호감도 조회
     *
     * @return 호감도, 대상이 없으면 0
     */
    private static double affinityOf(JsonNode relationships, Pattern name) {
        if (relationships != null && relationships.isArray()) {
            for (JsonNode r : relationships) {
                if (name.matcher(r.path("targetName").asString("")).find()) return r.path("affinity").asDouble(0);
            }
        }
        return 0;
    }

    /**
     * [6] 첫 번째 일치 문자열만 치환 (정규식 미사용)
     */
    private static String replaceFirst(String text, String target, String replacement) {
        int i = text.indexOf(target);
        return i < 0 ? text : text.substring(0, i) + replacement + text.substring(i + target.length());
    }
}
