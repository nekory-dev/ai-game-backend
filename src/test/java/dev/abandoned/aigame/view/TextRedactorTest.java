package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** TextRedactor 검증: Noa 이름, 티어, 능력치를 호감도 단계(잠김, 이름만 공개, 완전 공개)별로 자리표시자로 치환. */
class TextRedactorTest {

    /** [1] 전부 잠긴 상태(호감도 0) */
    private static GateState locked() { return new GateState("Alex", Map.of("noa", 0.0), Set.of(), false, false, "s"); }
    /** [2] 이름만 공개된 상태(호감도 150) */
    private static GateState nameOnly() { return new GateState("Alex", Map.of("noa", 150.0), Set.of(), false, false, "s"); }
    /** [3] 능력치까지 공개된 상태(호감도 300) */
    private static GateState open() { return new GateState("Alex", Map.of("noa", 300.0), Set.of(), false, false, "s"); }

    /** [4] TextRedactor.redact 호출 단축 */
    private static String redact(String text, GateState s) { return TextRedactor.redact(text, s); }

    /** [5] 실명 표기(Noa, Noa, R.I.A.)는 {{NOA_NAME}} 토큰으로 바꾸고 한국어 조사는 그대로 유지, 코드명 N0-A 는 항상 공개 */
    @Test
    void namesBecomeATokenAndKoreanParticlesStayAttached() {
        assertThat(redact("Noa는 조용히 웃었다. Noa의 손이 떨렸다.", locked()))
                .isEqualTo("{{NOA_NAME}}는 조용히 웃었다. {{NOA_NAME}}의 손이 떨렸다.");
        assertThat(redact("Noa, NOA, N0-A and noa", locked())).isEqualTo("{{NOA_NAME}}, {{NOA_NAME}}, N0-A and {{NOA_NAME}}");
        assertThat(redact("R.I.A. 프로토콜", locked())).isEqualTo("{{NOA_NAME}} 프로토콜");
    }

    /** [5-1] 코드명은 본문에 그대로 보이고, 같은 줄의 실명만 가려진다. Rowan 이스터에그 중에는 코드명도 가린다 */
    @Test
    void theCodenameStaysVisibleInTheStoryExceptDuringTheRowanEgg() {
        assertThat(redact("N0-A 가 케스트럴 서버를 뚫었다. N0-A (Noa) 의 흔적이다.", locked()))
                .isEqualTo("N0-A 가 케스트럴 서버를 뚫었다. N0-A ({{NOA_NAME}}) 의 흔적이다.");
        var egg = new GateState("Alex", Map.of("noa", 0.0), Set.of(), true, false, "s");
        assertThat(redact("N0-A 가 나타났다", egg)).isEqualTo("{{NOA_NAME}} 가 나타났다");
    }

    /** [5-2] 이중 인격 표기: PERSONA:NOA 의 NOA 는 이름 공개 전 가려지고, PERSONA:N0-A 는 코드명이라 보이며 Rowan 이스터에그 중에는 둘 다 가린다 */
    @Test
    void personaLabelsFollowTheSameNameRules() {
        assertThat(redact("PERSONA:NOA 가 연기한다. PERSONA:N0-A 가 나온다.", locked()))
                .isEqualTo("PERSONA:{{NOA_NAME}} 가 연기한다. PERSONA:N0-A 가 나온다.");
        assertThat(redact("PERSONA:NOA(츤데레)", locked())).isEqualTo("PERSONA:{{NOA_NAME}}(츤데레)");
        assertThat(redact("PERSONA:NOA 가 연기한다.", nameOnly())).isEqualTo("PERSONA:NOA 가 연기한다.");
        var egg = new GateState("Alex", Map.of("noa", 0.0), Set.of(), true, false, "s");
        assertThat(redact("PERSONA:NOA 와 PERSONA:N0-A", egg)).isEqualTo("PERSONA:{{NOA_NAME}} 와 PERSONA:{{NOA_NAME}}");
    }

    /** [6] Noa 철자를 포함할 뿐인 단어(마리아, Maria, material, 시리아)는 변경 없음 */
    @Test
    void wordsThatMerelyContainNoaAreLeftAlone() {
        String text = "성모 마리아 상, Maria 와 material, 시리아 지역";
        assertThat(redact(text, locked())).isEqualTo(text);
    }

    /** [7] 티어 70 은 Noa에 관한 줄에서만 {{NOA_TIER}} 로 치환, 다른 인물과 일반 숫자는 유지 */
    @Test
    void theTierIsHiddenOnlyOnLinesAboutHer() {
        String text = "- Noa / 20세 / 여성 / 70 (최상위 해커)\n- Wren / 22세 / 여성 / 70 (용병)\n호감도 70% 상승";
        assertThat(redact(text, locked())).isEqualTo(
                "- {{NOA_NAME}} / 20세 / 여성 / {{NOA_TIER}} (최상위 해커)\n- Wren / 22세 / 여성 / 70 (용병)\n호감도 70% 상승");
        assertThat(redact("알 수 없는 존재: 티어 70", locked())).isEqualTo("알 수 없는 존재: 티어 {{NOA_TIER}}");
    }

    /** [8] 능력치 잠김 동안 Noa의 레지스트리 줄은 전체 마스킹, 이름만 공개 상태에서는 이름만 노출, 공개 상태에서는 원문 */
    @Test
    void herWholeRegistryLineIsMaskedWhileHerStatsAreLocked() {
        String block = "[ 👤 CHARACTER REGISTRY ]\n- Alex / 22세 / 남성 / 45 / 용병\n- Noa / 20세 / 여성 / 70 (최상위 해커) / 해커\n- Rowan / 26세 / 여성 / 46 / 로커";
        // 전부 잠김: 이름과 모든 능력치가 토큰
        assertThat(redact(block, locked())).isEqualTo(
                "[ 👤 CHARACTER REGISTRY ]\n- Alex / 22세 / 남성 / 45 / 용병\n"
                        + "- {{NOA_NAME}} / {{NOA_STATS}} / {{NOA_STATS}} / {{NOA_STATS}} / {{NOA_STATS}}\n- Rowan / 26세 / 여성 / 46 / 로커");
        // 이름만 공개: 능력치는 토큰
        assertThat(redact(block, nameOnly())).contains("- Noa / {{NOA_STATS}} / {{NOA_STATS}} / {{NOA_STATS}} / {{NOA_STATS}}")
                .doesNotContain("최상위").doesNotContain("해커").doesNotContain("20세");
        // 공개: 원문 유지
        assertThat(redact(block, open())).isEqualTo(block);
    }

    /** [9] 이름과 영문 표기 조합(Noa (Noa))은 토큰 하나로 처리 */
    @Test
    void aNameWithItsEnglishFormIsOneToken() {
        assertThat(redact("- Noa (Noa) / 20세 / 여성 / 70 / 해커", nameOnly()))                       // 이름 공개: 그대로 노출
                .isEqualTo("- Noa (Noa) / {{NOA_STATS}} / {{NOA_STATS}} / {{NOA_STATS}} / {{NOA_STATS}}");
        assertThat(redact("이름: Noa (Noa)", locked())).isEqualTo("이름: {{NOA_NAME}}");
    }

    /** [10] 다른 인물의 레지스트리 줄은 티어 숫자가 같아도 변경 없음 */
    @Test
    void aRegistryLineOfSomeoneElseIsNotTouchedEvenIfItMentionsTheTier() {
        String line = "- Wren / 20세 / 여성 / 70 (반토르 정예) / 전사";
        assertThat(redact(line, locked())).isEqualTo(line);
    }

    /** [11] 70 을 포함할 뿐인 숫자(170, 700, 7.70, 70.5)는 변경 없음 */
    @Test
    void numbersThatMerelyContain70AreLeftAlone() {
        assertThat(redact("Noa 170 700 7.70 70.5", locked())).isEqualTo("{{NOA_NAME}} 170 700 7.70 70.5");
    }

    /** [12] 이름이 공개되어도 티어는 계속 {{NOA_TIER}} 로 가림 */
    @Test
    void aKnownNameKeepsTheNameButStillHidesTheTier() {
        assertThat(redact("Noa / 70", nameOnly())).isEqualTo("Noa / {{NOA_TIER}}");
    }

    /** [13] 완전 공개 후에는 텍스트 변경 없음 */
    @Test
    void nothingChangesOnceEverythingIsUnlocked() {
        String text = "Noa / 70\nNoa는 웃었다.";
        assertThat(redact(text, open())).isEqualTo(text);
    }

    /** [14] 이미 치환된 텍스트를 다시 치환해도 결과 동일 (멱등) */
    @Test
    void redactingTwiceChangesNothingMore() {
        String once = redact("Noa는 티어 70 이다. Noa!", locked());
        assertThat(redact(once, locked())).isEqualTo(once);
    }

    /** [15] null 과 빈 문자열은 그대로 반환 */
    @Test
    void nullAndEmptyPassThrough() {
        assertThat(redact(null, locked())).isNull();
        assertThat(redact("", locked())).isEmpty();
    }

    /** [16] 줄바꿈 구조 유지 */
    @Test
    void lineBreaksAreKeptExactly() {
        assertThat(redact("Noa\n\nNoa\n", locked())).isEqualTo("{{NOA_NAME}}\n\n{{NOA_NAME}}\n");
    }
}
