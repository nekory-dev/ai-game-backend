package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.CharacterNames;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 일본어 이름(가타카나)은 공백 없이 이어지는 글에서 찾으므로, 다른 단어 안의 같은 글자는 이름이 아니다. */
class JapaneseNamePatternTest {

    private static GateState locked() { return new GateState("アレックス", Map.of("noa", 0.0), Set.of(), false, false, "s"); }

    private static boolean finds(String regex, String text) { return Pattern.compile(regex).matcher(text).find(); }

    /** [1] 이름은 조사나 구두점이 붙어도 찾고, 가타카나 단어 안의 같은 글자는 건너뛴다 */
    @Test
    void namesAreFoundButWordsContainingThemAreNot() {
        for (String ok : new String[] {"ノアが笑った", "「ノア」と呼ぶ", "ローワンとノア", "ノア、来て", "アレックスはノアを見た"}) assertThat(finds(CharacterNames.JA_NOA, ok)).as(ok).isTrue();
        for (String word : new String[] {"リアル", "リアクション", "エリア", "マリア", "ジュリア", "リアリティ"}) assertThat(finds(CharacterNames.JA_NOA, word)).as(word).isFalse();
        assertThat(finds(CharacterNames.JA_ROWAN, "ローワンは言った")).isTrue();
        for (String word : new String[] {"ミナミ", "ミナト", "カミナリ"}) assertThat(finds(CharacterNames.JA_ROWAN, word)).as(word).isFalse();
        for (String ok : new String[] {"エコーは目を開けた", "イブが笑う"}) assertThat(finds(CharacterNames.JA_ECHO, ok)).as(ok).isTrue();
        for (String word : new String[] {"イブニング", "クリスマスイブニング", "イヴォーク"}) assertThat(finds(CharacterNames.JA_ECHO, word)).as(word).isFalse();
    }

    /** [2] 이름이 공개되기 전에는 Noa의 이름만 토큰으로 가려지고, 같은 글자의 다른 단어는 그대로다 */
    @Test
    void redactionMasksTheNameButNotLookalikeWords() {
        assertThat(TextRedactor.redact("ノアは静かに笑った。リアルな夢だった。エリアを離れた。", locked()))
                .isEqualTo("{{NOA_NAME}}は静かに笑った。リアルな夢だった。エリアを離れた。");
    }

    /** [3] 이름표는 일본어 표기를 인물로 인식하고, Echo의 다른 표기도 받는다. 일본어 게임은 가타카나 이름이 화면 이름이라 영문 이름을 붙이지 않는다 */
    @Test
    void namesTableKnowsJapanese() {
        assertThat(CharacterNames.idOf("ローワン")).isEqualTo("rowan");
        assertThat(CharacterNames.idOf("イブ")).isEqualTo("echo");
        assertThat(CharacterNames.nameOf("echo", "ja")).isEqualTo("エコー");
        assertThat(CharacterNames.labelOf("victor", "ja")).isEqualTo("ヴィクター");
        assertThat(CharacterNames.playerLabel("ja")).isEqualTo("プレイヤー");
        assertThat(CharacterNames.showsEnglishName("ja")).isFalse();
        assertThat(CharacterNames.showsEnglishName("en")).isTrue();
        assertThat(CharacterNames.showsEnglishAside("ja")).isFalse();
        assertThat(CharacterNames.idOf("ローワン", "ko")).as("한국어 게임은 한국어 이름만 프리셋으로 본다").isNull();
    }
}
