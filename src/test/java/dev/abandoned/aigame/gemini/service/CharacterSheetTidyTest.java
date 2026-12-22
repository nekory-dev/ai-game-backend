package dev.abandoned.aigame.gemini.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 시트 배경 문단 구분 보정 검증. */
class CharacterSheetTidyTest {

    private static ObjectNode sheet(String background) {
        ObjectNode o = JsonNodeFactory.instance.objectNode();
        o.put("background", background);
        return o;
    }

    /** [1] 한 줄 바꿈은 빈 줄 하나로, 3줄 이상 연속은 빈 줄 하나로, 줄 끝 공백과 앞뒤 공백은 제거 */
    @Test
    void paragraphBreaksAreUnifiedToOneBlankLine() {
        ObjectNode s = sheet("  첫 문단입니다. \n둘째 문단입니다.\n\n\n\n셋째 문단입니다.\r\n넷째 문단입니다.\n");
        CharacterSheetService.tidyBackground(s);
        assertThat(s.get("background").stringValue()).isEqualTo("첫 문단입니다.\n\n둘째 문단입니다.\n\n셋째 문단입니다.\n\n넷째 문단입니다.");
    }

    /** [2] 줄바꿈이 없는 본문은 그대로 두고, 배경이 없거나 문자열이 아니면 변경 없음 */
    @Test
    void textWithoutBreaksAndNonStringValuesAreLeftAlone() {
        ObjectNode one = sheet("줄바꿈이 없는 한 덩어리 본문.");
        CharacterSheetService.tidyBackground(one);
        assertThat(one.get("background").stringValue()).isEqualTo("줄바꿈이 없는 한 덩어리 본문.");

        ObjectNode none = JsonNodeFactory.instance.objectNode();
        CharacterSheetService.tidyBackground(none);
        assertThat(none.has("background")).isFalse();

        ObjectNode number = JsonNodeFactory.instance.objectNode();
        number.put("background", 7);
        CharacterSheetService.tidyBackground(number);
        assertThat(number.get("background").intValue()).isEqualTo(7);
    }
}
