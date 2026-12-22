package dev.abandoned.aigame.game;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 프리셋 인물의 언어별 이름표. 이름 글자를 코드에서 직접 비교하지 않고 이 표를 거쳐 id 로 판정한다.
 *
 * <p>한국어 게임은 한국어 이름, 영어 게임은 영어 이름이 상태의 식별자다 (프롬프트 입력, 화면, 판정 모두 같은 이름).
 * 이용자가 다른 언어의 표준 이름을 입력하거나 모델이 섞어 써도 같은 인물로 읽는다 (예: Alex, Alex).
 * 새 언어를 추가할 때는 {@link #NAMES} 에 열을 더하고 game/{언어}/ 데이터의 이름과 맞춘다 ({@code CharacterNamesTest} 가 대조).
 */
public final class CharacterNames {

    public static final String DEFAULT_LANGUAGE = "ko";

    /** id -> 언어 코드 -> 표준 이름. 한국어 항목은 meta.json nameToIdMap 과 같다. */
    private static final Map<String, Map<String, String>> NAMES = new LinkedHashMap<>();
    /** 플레이어를 가리키는 일반 호칭 (인물이 아닌 자리 표기) */
    private static final Map<String, String> PLAYER = Map.of("ko", "플레이어", "en", "Player", "ja", "プレイヤー");
    /** 소문자 이름 -> id (모든 언어의 표준 이름과 id 자체) */
    private static final Map<String, String> BY_NAME = new LinkedHashMap<>();

    private static void add(String id, String ko, String en, String ja) {
        NAMES.put(id, Map.of("ko", ko, "en", en, "ja", ja));
        BY_NAME.put(ko.toLowerCase(Locale.ROOT), id);
        BY_NAME.put(en.toLowerCase(Locale.ROOT), id);
        BY_NAME.put(ja, id);
    }

    static {
        add("alex", "Alex", "Alex", "アレックス");
        add("rowan", "Rowan", "Rowan", "ローワン");
        add("noa", "Noa", "Noa", "ノア");
        add("jules", "Jules", "Jules", "ジュールズ");
        add("wren", "Wren", "Wren", "レン");
        add("victor", "Victor", "Victor", "ヴィクター");
        add("dana", "Dana", "Dana", "ダナ");
        add("echo", "Echo", "Echo", "エコー");
        BY_NAME.put("イブ", "echo");   // Echo의 다른 표기 (모델이 섞어 쓸 수 있음)
    }

    /** 가타카나와 장음 기호 (일본어 이름이 다른 가타카나 단어 안에 있는 경우를 가리는 경계) */
    private static final String KANA = "[ァ-ヺー]";
    /** 가타카나, 장음, 반각 가타카나 */
    private static final String KANA_ANY = "[ァ-ヺーｦ-ﾟ]";
    /** 일본어 이름 정규식 조각: 가타카나가 앞뒤로 이어지면 다른 단어로 본다 (예: ノア 는 リアル, エリア 안에서 이름이 아니다) */
    public static final String JA_ROWAN = "(?<!" + KANA + ")ローワン(?!" + KANA + ")";
    public static final String JA_NOA = "(?<!" + KANA + ")ノア(?!" + KANA + ")";
    public static final String JA_ECHO = "(?<!" + KANA + ")(?:エコー|イブ)(?!" + KANA + ")";

    private CharacterNames() { }

    /**
     * [1] 이름으로 인물 id 조회 (모든 언어의 표준 이름, 영어는 대소문자 무시, 앞뒤 공백은 다른 이름으로 본다)
     *
     * @return 프리셋 인물이 아니면 null
     */
    public static String idOf(String name) {
        return name == null ? null : BY_NAME.get(name.toLowerCase(Locale.ROOT));
    }

    /**
     * [1-1] 게임 언어 기준 이름 조회: 한국어 게임은 한국어 이름만, 그 밖의 언어는 그 언어와 한국어 이름을 인물로 본다
     *
     * 한국어 게임에서 영어 이름을 입력한 플레이어는 프리셋이 아닌 직접 만든 인물로 취급한다 (원본 규칙 유지).
     */
    public static String idOf(String name, String lang) {
        String id = idOf(name);
        if (id == null || lang == null || !DEFAULT_LANGUAGE.equals(lang)) return id;
        return NAMES.get(id).get(DEFAULT_LANGUAGE).equals(name) ? id : null;
    }

    /** [1-2] 게임 언어 기준으로 이름이 지정한 인물인지 ({@link #idOf(String, String)} 규칙) */
    public static boolean is(String name, String id, String lang) {
        return id.equals(idOf(name, lang));
    }

    /** [2] 이름이 지정한 인물(id)의 표준 이름 중 하나인지 */
    public static boolean is(String name, String id) {
        return id.equals(idOf(name));
    }

    /** [3] Alex 여부 (Alex 전용 규칙의 판정 기준) */
    public static boolean isAlex(String name) {
        return is(name, "alex");
    }

    /** [3-1] 문자열 값인 JSON 노드의 Alex 여부 (값이 없거나 문자열이 아니면 false) */
    public static boolean isAlex(JsonNode name) {
        return name != null && name.isString() && isAlex(name.stringValue());
    }

    /** [3-2] 문자열 값인 JSON 노드가 지정한 인물의 이름인지 */
    public static boolean is(JsonNode name, String id) {
        return name != null && name.isString() && is(name.stringValue(), id);
    }

    /**
     * [3-3] 글 속 Alex의 표준 이름(모든 언어)을 플레이어 이름으로 바꾼다
     *
     * 원문이 어느 언어로 쓰였든 같은 규칙이 적용되도록 모든 언어의 이름을 치환한다.
     */
    public static String replaceAlex(String text, String player) {
        String out = text;
        for (String name : NAMES.get("alex").values()) out = out.replace(name, player);
        return out;
    }

    /**
     * [3-4] 목록과 로그에 쓰는 이름 표기 (한국어는 영문 병기, 그 밖의 언어는 그 언어의 이름)
     *
     * @return 표에 없는 id 면 null
     */
    public static String labelOf(String id, String lang) {
        String name = nameOf(id, lang);
        if (name == null) return null;
        return lang == null || DEFAULT_LANGUAGE.equals(lang) ? name + " (" + NAMES.get(id).get("en") + ")" : name;
    }

    /**
     * [4] 언어별 표준 이름 (모르는 언어는 한국어)
     *
     * @return 표에 없는 id 면 null
     */
    public static String nameOf(String id, String lang) {
        Map<String, String> row = NAMES.get(id);
        return row == null ? null : row.getOrDefault(lang == null ? DEFAULT_LANGUAGE : lang, row.get(DEFAULT_LANGUAGE));
    }

    /** [5] 언어별 플레이어 일반 호칭 (한국어 플레이어, 영어 Player) */
    public static String playerLabel(String lang) {
        return PLAYER.getOrDefault(lang == null ? DEFAULT_LANGUAGE : lang, PLAYER.get(DEFAULT_LANGUAGE));
    }

    /** [6] 플레이어 일반 호칭 여부 (어느 언어든) */
    public static boolean isPlayerLabel(String name) {
        return name != null && PLAYER.values().stream().anyMatch(p -> p.equalsIgnoreCase(name.strip()));
    }

    /**
     * [6-1] 영문 이름을 화면 이름(displayName)으로 쓰는 언어 (영어만)
     *
     * 영어 게임은 영어 이름이 식별자라 같은 값이고, 일본어 게임은 가타카나 이름이 식별자이므로 영문 이름을 화면 이름으로 쓰지 않는다.
     */
    public static boolean showsEnglishName(String lang) {
        return "en".equals(lang);
    }

    /** [6-2] 인물 이름 옆에 영문 이름을 보조 표기로 붙이는 언어 (한국어, 영어. 일본어 게임은 붙이지 않는다) */
    public static boolean showsEnglishAside(String lang) {
        return DEFAULT_LANGUAGE.equals(lang) || "en".equals(lang);
    }

    /**
     * [6-3] 글에 금지어가 들어 있는지 (가타카나 금지어는 다른 가타카나 단어 안에서는 걸리지 않는다)
     *
     * 가타카나 단어 안의 같은 글자(Noa 대신 リアル, エリア)는 이름이 아니므로 막지 않는다. 그 밖의 금지어는 부분 문자열로 찾는다.
     *
     * @param lowerText 소문자로 바꾼 글
     * @param lowerTerm 소문자로 바꾼 금지어
     */
    public static boolean mentions(String lowerText, String lowerTerm) {
        if (lowerTerm.codePoints().anyMatch(c -> (c >= 0x30A0 && c <= 0x30FF) || (c >= 0xFF66 && c <= 0xFF9F))) {
            return java.util.regex.Pattern.compile("(?<!" + KANA_ANY + ")" + java.util.regex.Pattern.quote(lowerTerm) + "(?!" + KANA_ANY + ")").matcher(lowerText).find();
        }
        return lowerText.contains(lowerTerm);
    }

    /** [7] 등록된 인물 id 목록 (표 순서) */
    public static java.util.Set<String> ids() {
        return NAMES.keySet();
    }

    /** [8] 언어별 표준 이름 표 (id -> 이름, 데이터 대조와 시험용) */
    public static Map<String, String> table(String lang) {
        Map<String, String> out = new LinkedHashMap<>();
        NAMES.forEach((id, row) -> out.put(id, row.get(lang)));
        return out;
    }
}
