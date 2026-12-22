package dev.abandoned.aigame.view;

import dev.abandoned.aigame.game.CharacterNames;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 잠긴 Noa가 드러날 만한 자유 텍스트 (본문, 상태 블록, 로그, thinking) 를 자리표시 토큰으로 치환.
 * 프론트엔드는 토큰을 글리치 효과로 렌더링하고, 잠금 해제 후에는 같은 텍스트를 토큰 없이 다시 읽음.
 *
 * 문자 그대로의 언급만 잡을 수 있음. 돌려 말한 표현 (은발의 소녀 등) 은 못 잡음.
 */
public final class TextRedactor {
    private TextRedactor() {}

    public static final String NOA_NAME_TOKEN = "{{NOA_NAME}}";
    public static final String NOA_TIER_TOKEN = "{{NOA_TIER}}";
    /** 상태 블록에서 잠긴 Noa의 능력치 한 칸 (나이, 성별, 티어 문구, 특기) 을 대신하는 토큰. */
    public static final String NOA_STATS_TOKEN = "{{NOA_STATS}}";

    // 다른 단어 안은 제외: "마리아", "Maria" 는 Noa가 아니며, 토큰 자체의 "NOA" 도 다시 매칭되면 안 됨.
    // 코드명(N0-A, R-1A, R1A)은 항상 공개이므로 가림 대상이 아니다: 본문에서 코드명은 그대로 보이고 실명만 가린다.
    private static final Pattern NOA_NAME = Pattern.compile(
            "(?:(?<![가-힣A-Za-z{])(?:Noa|R\\.I\\.A\\.?|Noa|NOA|noa)(?![A-Za-z_])|" + CharacterNames.JA_NOA + ")");
    /** Noa에 관한 줄인지 판정할 때는 코드명도 포함 (티어 가림, 인물 목록 줄 판별에 사용) */
    private static final Pattern NOA = Pattern.compile(
            "(?:(?<![가-힣A-Za-z{])(?:Noa|R\\.I\\.A\\.?|N0-A|R-1A|R1A|Noa|NOA|noa)(?![A-Za-z_])|" + CharacterNames.JA_NOA + ")");
    private static final Pattern TIER = Pattern.compile("(?<![\\d.])70(?![\\d%]|\\.\\d)");
    /** 상태 블록 인물 목록의 한 줄: "- 이름 / 나이 / 성별 / 티어 / 특기". */
    private static final Pattern REGISTRY_LINE = Pattern.compile("^(\\s*-\\s*)([^/\\n]+?)(\\s*/\\s*)([^/\\n]*)(\\s*/\\s*)([^/\\n]*)(\\s*/\\s*)([^/\\n]*)(\\s*/\\s*)([^/\\n]*)$");

    /**
     * [1] 잠긴 Noa 관련 텍스트 마스킹
     *
     * 이름이 잠겼으면 Noa 실명을 NOA_NAME_TOKEN 으로 (코드명 N0-A 는 항상 공개라 그대로 둠, Rowan 이스터에그 중에는 코드명도 가림), 티어가 잠겼으면 Noa 관련 줄의 티어 수치를 NOA_TIER_TOKEN 으로 치환.
     * 인물 목록의 Noa 줄은 이름만 남기고 나머지 칸을 NOA_STATS_TOKEN 으로 치환. 둘 다 공개 상태면 원문 그대로 반환.
     *
     * @param text 원문 (null 또는 빈 문자열은 그대로 반환)
     * @param state 공개 판정 상태
     * @return 마스킹된 텍스트
     */
    public static String redact(String text, GateState state) {
        if (text == null || text.isEmpty()) return text;
        boolean hideName = !GateRules.noaNameUnlocked(state);
        boolean hideTier = !GateRules.noaTierUnlocked(state);
        if (!hideName && !hideTier) return text;

        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            // 클라이언트와 동일하게 Noa (또는 "???") 에 대한 줄에서만 티어를 가림
            boolean aboutNoa = NOA.matcher(line).find() || line.contains("???") || line.contains("알 수 없는 존재");
            if (hideTier && aboutNoa) {
                java.util.regex.Matcher registry = REGISTRY_LINE.matcher(line);
                if (registry.matches() && NOA.matcher(registry.group(2)).find()) {
                    // 인물 목록의 Noa 줄: 이름만 공개 가능, 나이/성별/티어/직업은 항상 가림
                    line = registry.group(1) + registry.group(2) + registry.group(3) + String.join(registry.group(3),
                            NOA_STATS_TOKEN, NOA_STATS_TOKEN, NOA_STATS_TOKEN, NOA_STATS_TOKEN);
                } else {
                    line = TIER.matcher(line).replaceAll(Matcher.quoteReplacement(NOA_TIER_TOKEN));
                }
            }
            if (hideName) {
                // Rowan 이스터에그 중에는 코드명도 기존처럼 가린다 (Noa의 흔적이 지워진 상태)
                Pattern namePattern = state.rowanEggActive() ? NOA : NOA_NAME;
                line = namePattern.matcher(line).replaceAll(Matcher.quoteReplacement(NOA_NAME_TOKEN));
                line = line.replace(NOA_NAME_TOKEN + " (" + NOA_NAME_TOKEN + ")", NOA_NAME_TOKEN);   // "Noa (Noa)" 는 하나의 이름으로 취급
            }
            lines[i] = line;
        }
        return String.join("\n", lines);
    }

    /** [2] Noa의 이름 중 하나인지 판정 (Noa 항목 탐색용) */
    public static boolean isNoaName(String name) {
        return name != null && NOA.matcher(name).find();
    }
}
