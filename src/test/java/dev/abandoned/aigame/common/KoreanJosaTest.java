package dev.abandoned.aigame.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 한국어 조사 쌍이 앞 글자 받침에 맞게 확정되는지 검증. */
class KoreanJosaTest {

    @Test
    void picksTheParticleByFinalConsonant() {
        assertThat(KoreanJosa.resolve("학교을(를) 본다")).isEqualTo("학교를 본다");
        assertThat(KoreanJosa.resolve("사람을(를) 본다")).isEqualTo("사람을 본다");
        assertThat(KoreanJosa.resolve("바다은(는) 넓다")).isEqualTo("바다는 넓다");
        assertThat(KoreanJosa.resolve("하늘은(는) 높다")).isEqualTo("하늘은 높다");
        assertThat(KoreanJosa.resolve("사람이(가)")).isEqualTo("사람이");
        assertThat(KoreanJosa.resolve("나무이(가)")).isEqualTo("나무가");
        assertThat(KoreanJosa.resolve("사람과(와) 함께")).isEqualTo("사람과 함께");
        assertThat(KoreanJosa.resolve("나무과(와) 함께")).isEqualTo("나무와 함께");
    }

    @Test
    void usesRoForRieulAndNoFinalConsonant() {
        assertThat(KoreanJosa.resolve("사람으로(로) 불렸다")).isEqualTo("사람으로 불렸다");
        assertThat(KoreanJosa.resolve("나무으로(로) 불렸다")).isEqualTo("나무로 불렸다");
        assertThat(KoreanJosa.resolve("칼으로(로) 베었다")).isEqualTo("칼로 베었다");   // ㄹ 받침은 로
    }

    @Test
    void handlesLatinNamesAndDigitsByRoughPronunciation() {
        assertThat(KoreanJosa.resolve("Zed을(를)")).isEqualTo("Zed를");   // d 는 어림 목록(l m n k p t g) 밖이라 받침 없음
        assertThat(KoreanJosa.resolve("Rin을(를)")).isEqualTo("Rin을");
        assertThat(KoreanJosa.resolve("Neo을(를)")).isEqualTo("Neo를");
    }

    @Test
    void skipsAnAliasInParentheses() {
        assertThat(KoreanJosa.resolve("홍길동 (별칭)과(와) 함께")).isEqualTo("홍길동 (별칭)과 함께");
        assertThat(KoreanJosa.resolve("바다 (Sea)과(와) 함께")).isEqualTo("바다 (Sea)와 함께");
    }

    @Test
    void leavesTextWithoutPairsUntouched() {
        assertThat(KoreanJosa.resolve("아무 조사도 없다")).isEqualTo("아무 조사도 없다");
        assertThat(KoreanJosa.resolve(null)).isNull();
        assertThat(KoreanJosa.resolve("(괄호) 뿐")).isEqualTo("(괄호) 뿐");
    }

    @Test
    void resolvesEveryPairInASentence() {
        assertThat(KoreanJosa.resolve("하늘은(는) 바다을(를) 보고, 사람과(와) 나무이(가) 본다"))
                .isEqualTo("하늘은 바다를 보고, 사람과 나무가 본다");
    }
}
