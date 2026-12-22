package dev.abandoned.aigame.game.session.logic;

import dev.abandoned.aigame.common.KoreanJosa;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 플레이어별 핵심 캐릭터 DB 생성. TS constants.ts generateCoreLoreData 이식. */
public final class CoreDataFactory {
    private CoreDataFactory() {}

    private static final String PLAYER = "{{PLAYER_NAME}}";

    /**
     * [1] 플레이어 이름/나이 기준 핵심 캐릭터 DB 생성
     *
     * 템플릿은 deepCopy 후 가공할 것 (원본 불변).
     *
     * @param rawName 플레이어 이름 (앞뒤 공백 제거)
     * @param ageText 나이 문자열 (숫자 이외 제거 후 해석)
     * @return 호칭이 치환된 캐릭터 항목 배열
     */
    public static ArrayNode generate(GameData data, String rawName, String ageText) {
        return generate(data, rawName, ageText, CallSigns.KO);
    }

    /**
     * [1-1] 호칭 문구 묶음 (게임 언어별). 본인, Rowan 호칭, Rowan가 화났을 때 이름을 붙인 호칭, Wren 호칭, Jules가 어릴 때 부르는 말.
     * 이름이 들어갈 자리는 {name}. Jules의 애칭 항목은 문구 파일에 키가 있는 언어만 쓴다 (없으면 null/빈 맵: 나이에 따라 꼬맹이 또는 이름).
     *
     * @param julesNamed     프리셋이 아닌 플레이어를 Jules가 부르는 말 ({name} 자리에 이름), 없으면 null
     * @param julesNicknames 프리셋 인물 id -> Jules가 그 인물을 부르는 애칭
     * @param wrenNicknames 프리셋 인물 id -> Wren가 그 인물을 부르는 호칭 (없는 인물은 wrenNamed)
     */
    public record CallSigns(String self, String rowan, String rowanNamed, String wrenNamed, String kid,
                            String julesNamed, java.util.Map<String, String> julesNicknames, java.util.Map<String, String> wrenNicknames) {
        public static final CallSigns KO = new CallSigns("본인", "자기, 자기야", "자기, 자기야, {name} (화났을 때만)", "야, {name}", "꼬맹이");

        public CallSigns(String self, String rowan, String rowanNamed, String wrenNamed, String kid) {
            this(self, rowan, rowanNamed, wrenNamed, kid, null, java.util.Map.of(), java.util.Map.of());
        }

        /** [1] 문구 번들에서 호칭 문구 조회 (키가 없으면 한국어 값) */
        public static CallSigns of(java.util.Map<String, String> strings) {
            java.util.Map<String, String> nicknames = new java.util.LinkedHashMap<>();
            java.util.Map<String, String> wrenNicks = new java.util.LinkedHashMap<>();
            for (String id : CharacterNames.ids()) {
                String nick = strings.get("npc.callsign_jules_" + id);
                if (nick != null) nicknames.put(id, nick);
                String wrenNick = strings.get("npc.callsign_wren_" + id);
                if (wrenNick != null) wrenNicks.put(id, wrenNick);
            }
            return new CallSigns(
                    strings.getOrDefault("npc.callsign_self", KO.self()),
                    strings.getOrDefault("npc.callsign_rowan", KO.rowan()),
                    strings.getOrDefault("npc.callsign_rowan_named", KO.rowanNamed()),
                    strings.getOrDefault("npc.callsign_wren_named", KO.wrenNamed()),
                    strings.getOrDefault("npc.callsign_kid", KO.kid()),
                    strings.get("npc.callsign_jules_named"),
                    java.util.Map.copyOf(nicknames),
                    java.util.Map.copyOf(wrenNicks));
        }
    }

    /**
     * [1-2] 코어 데이터 생성 (호칭 문구를 게임 언어로 지정)
     */
    public static ArrayNode generate(GameData data, String rawName, String ageText, CallSigns signs) {
        return generate(data, rawName, ageText, signs, rawName.strip());
    }

    /**
     * [1-3] 코어 데이터 생성 (설정 글에 들어갈 플레이어 이름을 따로 지정)
     *
     * 판정은 입력한 이름(식별자)으로 하고, {{PLAYER_NAME}} 과 호칭 문구에는 화면 이름(영어 게임은 영문 이름)을 쓴다.
     *
     * @param shownName 글에 들어갈 이름
     */
    public static ArrayNode generate(GameData data, String rawName, String ageText, CallSigns signs, String shownName) {
        String playerName = rawName.strip();
        int playerAge = parseAge(ageText);
        ArrayNode result = JsonNodeFactory.instance.arrayNode();

        for (ObjectNode template : data.coreLoreData()) {
            ObjectNode entry = template.deepCopy();
            for (String field : new String[] {"name", "relation", "callSign", "personality", "background"}) {
                if (entry.path(field).isString() && !entry.path(field).stringValue().isEmpty()) {
                    entry.put(field, KoreanJosa.resolve(entry.get(field).stringValue().replace(PLAYER, shownName)));
                }
            }
            switch (entry.path("id").asString("")) {
                case "rowan" -> entry.put("callSign",
                        CharacterNames.is(playerName, "rowan") ? signs.rowan() : signs.rowanNamed().replace("{name}", shownName));
                case "wren" -> {
                    String playerId = CharacterNames.idOf(playerName);
                    String nickname = playerId == null ? null : signs.wrenNicknames().get(playerId);   // 불변 맵은 null 키 조회 불가
                    entry.put("callSign", CharacterNames.is(playerName, "wren") ? signs.self()
                            : nickname != null ? nickname : signs.wrenNamed().replace("{name}", shownName));
                }
                case "jules" -> {
                    String callSign = entry.path("callSign").asString("");
                    String playerId = CharacterNames.idOf(playerName);
                    String nickname = playerId == null ? null : signs.julesNicknames().get(playerId);   // 불변 맵은 null 키 조회 불가
                    if (CharacterNames.is(playerName, "jules")) entry.put("callSign", signs.self());
                    else if (nickname != null) entry.put("callSign", replaceFirst(callSign, "{{JULES_CALLSIGN}}", nickname));
                    else if (signs.julesNamed() != null)
                        entry.put("callSign", replaceFirst(callSign, "{{JULES_CALLSIGN}}", signs.julesNamed().replace("{name}", shownName)));
                    else if (playerAge < 24) entry.put("callSign", replaceFirst(callSign, "{{JULES_CALLSIGN}}", signs.kid()));
                    else entry.put("callSign", replaceFirst(callSign, "{{JULES_CALLSIGN}}", shownName));
                }
                case "noa" -> {
                    if (CharacterNames.is(playerName, "noa")) entry.put("callSign", signs.self());
                }
                default -> { }
            }
            result.add(entry);
        }
        return result;
    }

    /**
     * [2] 나이 문자열 해석
     *
     * JS parseInt(age.replace(/[^0-9]/g, '')) || 20 과 동일하게 처리할 것 (0도 20으로 대체).
     *
     * @return 해석 불가 또는 0이면 20
     */
    static int parseAge(String ageText) {
        if (ageText == null) return 20;
        String digits = ageText.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return 20;
        try {
            int n = Integer.parseInt(digits);
            return n == 0 ? 20 : n;
        } catch (NumberFormatException e) {
            return 20;
        }
    }

    private static String replaceFirst(String text, String target, String replacement) {
        int i = text.indexOf(target);
        return i < 0 ? text : text.substring(0, i) + replacement + text.substring(i + target.length());
    }

    /**
     * [3] JSON 프로필(name, age)로 핵심 캐릭터 DB 생성
     *
     * 테스트 및 프로필 보유 호출부용 오버로드.
     */
    public static ArrayNode generate(GameData data, JsonNode profile) {
        return generate(data, profile, CallSigns.KO);
    }

    /** [3-1] 프로필 보유 호출부용 (호칭 문구를 게임 언어로 지정) */
    public static ArrayNode generate(GameData data, JsonNode profile, CallSigns signs) {
        return generate(data, profile.path("name").asString(""), profile.path("age").asString("20"), signs);
    }

    /** [3-2] 프로필 보유 호출부용 (호칭 문구와 글에 보일 이름을 지정) */
    public static ArrayNode generate(GameData data, JsonNode profile, CallSigns signs, String shownName) {
        return generate(data, profile.path("name").asString(""), profile.path("age").asString("20"), signs, shownName);
    }
}
