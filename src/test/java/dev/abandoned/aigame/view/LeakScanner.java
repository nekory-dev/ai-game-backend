package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.GameData;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 잠긴 Noa(와 Echo)에 관해 클라이언트 응답에 있으면 안 되는 문자열 검출 도구.
 * 금지 문자열을 게임 데이터에서 직접 뽑으므로 설정에 새 비밀이 추가되어도 이 클래스 수정 없이 반영됨.
 * 클라이언트가 받는 응답을 검사하는 모든 테스트에서 공용으로 사용.
 */
public final class LeakScanner {
    private LeakScanner() {}

    /**
     * [1] Noa의 이름과 코어 항목의 식별 가능한 조각 목록 생성
     *
     * 코드네임 N0-A 는 이름이 잠긴 동안 의도적으로 노출되므로 제외. 숫자만으로 된 티어는 검색 대상에서 제외.
     * 괄호 안 조각은 다른 캐릭터 항목에 없는 것만 포함.
     *
     * @return 빈 문자열을 뺀 금지 문자열 목록
     */
    public static List<String> forbiddenForNoa(GameData data) {
        JsonNode noa = data.coreLoreData().stream().filter(e -> "noa".equals(e.get("id").stringValue())).findFirst().orElseThrow();
        List<String> forbidden = new ArrayList<>(List.of("Noa", "Noa", "\"noa\""));
        for (String field : List.of("title", "origin", "tier", "job", "gear")) {
            String value = noa.get(field).stringValue();
            // 숫자만("70")은 id, 타임스탬프에도 있어 검색 불가. 마스킹은 기록되는 위치(TextRedactorTest, 레지스트리 줄)에서 검증하고
            // 뒤에 설명이 붙은 티어만 검색 대상으로 사용
            if (field.equals("tier") && value.matches("\\d+")) continue;
            forbidden.add(shortened(value));
        }
        for (String field : List.of("appearance", "personality", "background")) forbidden.add(shortened(noa.get(field).stringValue()));
        // 티어, 직업, 출신 뒤 괄호 안 설명("70 (최상위 해커)")도 Noa를 드러내지만, 다른 캐릭터 항목에 없는 조각만 대상:
        // "알려지지 않음", "해커" 는 설정 전반에 쓰이는 일반 단어
        for (String field : List.of("tier", "job", "origin")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(([^)]+)\\)").matcher(noa.get(field).stringValue());
            while (m.find()) {
                String fragment = m.group(1);
                if (fragment.matches("[a-z]+")) continue;   // 소문자 한 단어(예: 영어의 unknown)는 설정 전반과 시스템 문구에 쓰이는 일반 단어
                boolean elsewhere = data.coreLoreData().stream().filter(e -> !"noa".equals(e.get("id").stringValue()))
                        .anyMatch(e -> e.toString().contains(fragment));
                if (!elsewhere) forbidden.add(fragment);
            }
        }
        return forbidden.stream().filter(f -> !f.isBlank()).toList();
    }

    /**
     * [2] 아직 등장하지 않았거나 정체가 공개되지 않은 Echo의 이름과 텍스트 조각 목록 생성
     *
     * @param includeHiddenOnly true 면 이름과 공개 상태 설명은 제외하고 숨겨진 배경, 정체 공개 규칙 문구만 대상
     * @return 빈 문자열을 뺀 금지 문자열 목록
     */
    public static List<String> forbiddenForEcho(GameData data, boolean includeHiddenOnly) {
        JsonNode echo = data.extraNpcData().stream().filter(e -> "echo".equals(e.get("id").stringValue())).findFirst().orElseThrow();
        JsonNode rules = data.galleryData().get("rules");
        List<String> forbidden = new ArrayList<>();
        if (!includeHiddenOnly) forbidden.addAll(List.of("Echo", "Echo", "\"echo\""));
        forbidden.add(shortened(echo.get("hiddenBackground").stringValue()));
        forbidden.add(shortened(rules.get("echoDescriptionRevealed").stringValue()));
        forbidden.add(shortened(rules.get("echoHesitation").stringValue()));
        if (!includeHiddenOnly) {
            for (String field : List.of("background", "appearance", "cyberware", "job")) forbidden.add(shortened(echo.get(field).stringValue()));
            forbidden.add(shortened(rules.get("echoDescriptionHidden").stringValue()));
        }
        return forbidden.stream().filter(f -> !f.isBlank()).toList();
    }

    /** [3] 앞뒤 공백 제거 후 앞 18자만 사용 (긴 텍스트의 식별용 조각) */
    private static String shortened(String text) {
        String t = text.strip();
        return t.length() > 18 ? t.substring(0, 18) : t;
    }

    /**
     * [4] 응답 문자열에 금지 문자열이 하나라도 있으면 실패
     *
     * @param response 검사 대상(toString 으로 변환)
     * @param forbidden 금지 문자열 목록
     */
    public static void assertNoLeak(Object response, List<String> forbidden) {
        String json = response.toString();
        for (String f : forbidden) {
            // 영문자만으로 된 이름(Noa, Echo)은 더 긴 영어 단어(Even, Every) 안의 조각이 아니라 단어로 있을 때만 누출로 본다. 한글과 붙은 것은 그대로 잡는다.
            if (f.matches("[A-Za-z]+")) {
                assertThat(java.util.regex.Pattern.compile("(?<![A-Za-z])" + java.util.regex.Pattern.quote(f) + "(?![A-Za-z])").matcher(json).find()).as("leaked: " + f).isFalse();
            } else {
                assertThat(json).as("leaked: " + f).doesNotContain(f);
            }
        }
    }
}
