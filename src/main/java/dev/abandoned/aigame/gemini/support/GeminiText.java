package dev.abandoned.aigame.gemini.support;

import static dev.abandoned.aigame.gemini.support.JsValue.*;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.PromptLanguage;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** geminiBackend.ts 텍스트 헬퍼 이식 (cleanName, extractJson, 캐시 해시 등). 동작은 원본과 동일하게 유지. */
@Component
public class GeminiText {

    private static final Pattern NAME_EDGES = re("^[-*•_\\[" + WS_CLASS_BODY + "]+|[-*•_\\]" + WS_CLASS_BODY + "]+\\z");
    private static final Pattern PARENS = re("\\([^)]+\\)");
    private static final Pattern ANY_WS = re(S);

    /** 이름 대신 쓰이는 별칭 (소문자) -> 인물 id. Noa의 정체를 가리는 표기도 Noa로 모은다. */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("n0-a", "noa"), Map.entry("n0a", "noa"), Map.entry("unknown", "noa"),
            Map.entry("???", "noa"), Map.entry("알수없는존재", "noa"), Map.entry("신원미상", "noa"));

    private static final Pattern FENCE = re("```(?:json)?" + S + "*([\\s\\S]*?)" + S + "*```", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_COMMA = re(",\\s*([\\]}])".replace("\\s", S));
    private static final Pattern CONTROL_CHARS = re("[\\u0000-\\u001F\\u007F-\\u009F]");

    /** 인물 이름은 {@link CharacterNames} 가 정한다 (데이터 인자는 호환을 위해 유지) */
    public GeminiText(GameData data) { }

    /**
     * [1] 이름 정규화 (JsonNode 입력)
     *
     * JS 동작 재현 (문자열이 아니면 {@code replace} 호출 TypeError).
     *
     * @throws JsTypeError 문자열이 아닌 값일 때 발생
     */
    public String cleanName(JsonNode raw) {
        if (!isString(raw)) {
            throw new JsTypeError("Cannot read properties of " + (undefined(raw) ? "undefined" : raw.isNull() ? "null" : "a non-string value") + " (reading 'replace')");
        }
        return cleanName(raw.stringValue());
    }

    /**
     * [2] 캐릭터 이름 정규화
     *
     * 앞뒤 장식 문자와 괄호 부분, 공백을 제거한 뒤 별칭 표와 ID 역조회로 표준 한글 이름 반환. 해당 없으면 정리된 이름 그대로.
     */
    public String cleanName(String rawName) {
        String name = trim(NAME_EDGES.matcher(rawName).replaceAll(""));
        name = trim(PARENS.matcher(name).replaceAll(""));
        name = ANY_WS.matcher(name).replaceAll("");

        String lang = PromptLanguage.current();
        String lowerName = name.toLowerCase(Locale.ROOT);
        if (lowerName.equals("player")) return CharacterNames.playerLabel(lang);
        String id = ALIASES.get(lowerName);
        if (id == null) id = CharacterNames.idOf(lowerName);
        return id != null ? CharacterNames.nameOf(id, lang) : name;
    }

    /**
     * [3] ID 로 이름 역조회
     *
     * TS 원본: {@code Object.entries(NAME_TO_ID_MAP).find(([k, v]) => v === id)?.[0]}
     *
     * @return 없으면 null
     */
    public String idToName(String id) {
        return CharacterNames.nameOf(id, PromptLanguage.current());
    }

    /** [4] 이름으로 ID 조회 (TS 원본 {@code NAME_TO_ID_MAP[key]}, 없으면 null) */
    public String idForName(String key) { return CharacterNames.idOf(key); }

    /**
     * [5] 모델 응답에서 JSON 본문 추출
     *
     * 코드 펜스 제거, 첫 여는 중괄호부터 마지막 닫는 중괄호까지 절단, 후행 쉼표 제거, 제어 문자는 공백으로 치환.
     */
    public static String extractJson(String text) {
        String cleaned = trim(text);
        Matcher m = FENCE.matcher(cleaned);
        String result = m.find() ? trim(m.group(1)) : cleaned;

        int firstBrace = result.indexOf('{');
        int lastBrace = result.lastIndexOf('}');
        if (firstBrace != -1 && lastBrace != -1 && lastBrace > firstBrace) {
            result = result.substring(firstBrace, lastBrace + 1);
        } else if (firstBrace != -1) {
            result = result.substring(firstBrace);
        }
        result = TRAILING_COMMA.matcher(result).replaceAll("$1");
        result = CONTROL_CHARS.matcher(result).replaceAll(" ");
        return result;
    }

    /**
     * [6] 캐시 키 계산 (원본 Node 서버와 동일한 값)
     *
     * 프롬프트가 읽는 Echo 마일스톤은 키에 포함하지 않는다. 변경 금지(기존 키와 호환).
     */
    public static String generateCacheHash(JsonNode profile, JsonNode easter, JsonNode rowan, List<String> seenMilestones) {
        return generateCacheHash(profile, easter, rowan, seenMilestones, false);
    }

    /**
     * [7] 캐시 키 계산 (strict 옵션)
     *
     * 해시 대상은 프롬프트 버전, 프로필(이름/나이/성별), 이스터에그 플래그, 핵심 마일스톤(정렬)이다.
     *
     * @param strict true 면 정적 프롬프트가 읽는 나머지 마일스톤(ECHO_ENCOUNTERED, ECHO_REVEALED)도 키에 포함.
     *               false 면 스토리 진행이 다른 두 게임이 캐시를 공유해 더 진행된 쪽의 비밀이 노출될 수 있음.
     */
    public static String generateCacheHash(JsonNode profile, JsonNode easter, JsonNode rowan, List<String> seenMilestones, boolean strict) {
        String promptVersion = "v1.8-milestone-aware";
        String profileSummary = str(get(profile, "name")) + ":" + str(get(profile, "age")) + ":" + str(get(profile, "gender"));
        List<String> critical = new ArrayList<>();
        for (String m : seenMilestones) {
            if (m.equals("ROWAN_LOVER_DECEASED") || m.equals("NOA_NAME_REVEALED")
                    || (strict && (m.equals("ECHO_ENCOUNTERED") || m.equals("ECHO_REVEALED")))) critical.add(m);
        }
        critical.sort(null);
        String finalString = promptVersion + "|" + profileSummary + "|E:" + str(easter) + "|M:" + str(rowan) + "|MS:" + String.join(",", critical);
        return "hash_" + md5Hex(finalString);
    }

    /** [8] MD5 소문자 16진 문자열 (UTF-8 기준) */
    private static String md5Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final List<String> SIMPLE_MESSAGES = List.of("안녕", "그래", "응", "어", "속행", "계속", "알았어", "확인", ".", "?", "!", "하하", "음", "야", "이봐");

    /**
     * [9] 단순 메시지 판정
     *
     * TS 원본: {@code message.length < 20 && /^(안녕|그래|...|이봐|...)$/i.test(message.trim())}.
     * JS 동작 재현 (끝의 {@code ...} 대안은 정규식 와일드카드이므로 줄바꿈이 아닌 UTF-16 문자 3개면 모두 해당).
     */
    public static boolean isSimpleMessage(String message) {
        if (message.length() >= 20) return false;
        String t = trim(message);
        if (SIMPLE_MESSAGES.contains(t)) return true;
        if (t.length() != 3) return false;
        for (int i = 0; i < 3; i++) {
            char c = t.charAt(i);
            if (c == '\n' || c == '\r' || c == ' ' || c == ' ') return false;
        }
        return true;
    }

    /**
     * [10] 사고 토큰 수 산출
     *
     * 원본 폴백 체인 재현: SDK 에는 원시 메타데이터가 없으므로 total - (prompt + candidates), 0 이하이거나 계산 불가면 사고 텍스트 길이 기반 추정(길이 / 4.7 올림).
     */
    public static long thoughtTokens(GeminiGateway.Usage usage, String thinkingText) {
        double calculated = Double.NaN;
        if (usage.totalTokenCount() != null && usage.promptTokenCount() != null && usage.candidatesTokenCount() != null) {
            calculated = (double) usage.totalTokenCount() - ((double) usage.promptTokenCount() + usage.candidatesTokenCount());
        }
        double estimated = thinkingText != null && !thinkingText.isEmpty() ? Math.ceil(thinkingText.length() / 4.7) : 0;
        double maxed = Double.isNaN(calculated) ? Double.NaN : Math.max(0, calculated);
        if (!Double.isNaN(maxed) && maxed != 0) return (long) maxed;
        return (long) estimated;
    }
}
