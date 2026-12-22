package dev.abandoned.aigame;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import dev.abandoned.aigame.common.JsFormat;
import dev.abandoned.aigame.config.EnvApiKeyResolver;
import dev.abandoned.aigame.vectors.util.VectorMath;

import org.springframework.mock.env.MockEnvironment;

/** 스프링 컨텍스트 없는 단위 검증: JS 호환 숫자/문자열 포맷, 벡터 양자화, 코사인 유사도, API 키 탐색 순서. */
class UnitTests {

    /** [1] 숫자 문자열화가 JS Number toString 과 일치(지수 표기 경계 포함) */
    @Test
    void jsNumberFormatting() {
        assertThat(JsFormat.number(1)).isEqualTo("1");
        assertThat(JsFormat.number(-0.0)).isEqualTo("0");
        assertThat(JsFormat.number(0.5)).isEqualTo("0.5");
        assertThat(JsFormat.number(1.0 / 127)).isEqualTo("0.007874015748031496");
        assertThat(JsFormat.number(1700000000000.0)).isEqualTo("1700000000000");
        assertThat(JsFormat.number(0.0000001)).isEqualTo("1e-7");
        assertThat(JsFormat.number(1.5e-9)).isEqualTo("1.5e-9");
        assertThat(JsFormat.number(0.000001)).isEqualTo("0.000001");
        assertThat(JsFormat.number(1e21)).isEqualTo("1e+21");
        assertThat(JsFormat.number(-2.5e22)).isEqualTo("-2.5e+22");
    }

    /** [2] 문자열 인용이 JSON.stringify 와 일치(제어 문자, 짝 없는 서로게이트 이스케이프) */
    @Test
    void jsStringQuoting() {
        assertThat(JsFormat.quote("a\"b\\c\n\t\u0001한😀")).isEqualTo("\"a\\\"b\\\\c\\n\\t\\u0001한😀\"");
        assertThat(JsFormat.quote("\ud800")).isEqualTo("\"\\ud800\"");
    }

    /** [3] 양자화 시 .5 올림(JS Math.round 방식), 전부 0인 벡터의 scale 은 1 */
    @Test
    void quantizeRoundsHalvesUpLikeJs() {
        var q = VectorMath.quantize(new double[] {0.5, -0.25, 0.125, 0});
        assertThat(q.values()).containsExactly((byte) 127, (byte) -63, (byte) 32, (byte) 0);
        assertThat(q.scale()).isEqualTo(1.0 / 254);
        assertThat(VectorMath.quantize(new double[] {0, 0}).scale()).isEqualTo(1.0);
    }

    /** [4] 코사인 유사도: 동일 방향 1, 영벡터 0, 길이 불일치 NaN */
    @Test
    void cosine() {
        assertThat(VectorMath.cosine(new double[] {1, 0}, new byte[] {5, 0})).isEqualTo(1.0);
        assertThat(VectorMath.cosine(new double[] {0, 0}, new byte[] {5, 0})).isZero();
        assertThat(VectorMath.cosine(new double[] {1, 0, 0}, new byte[] {1, 0})).isNaN();
    }

    /** [5] API 키 탐색 순서(GEMINI_API_KEY, API_KEY, GOOGLE_API_KEY), 빈 값과 자리표시자 건너뛰기 */
    @Test
    void apiKeyLookupOrderAndPlaceholders() {
        var env = new MockEnvironment();
        assertThat(new EnvApiKeyResolver(env).hasKey()).isFalse();
        env.setProperty("GEMINI_API_KEY", "MY_GEMINI_API_KEY");
        env.setProperty("API_KEY", "   ");
        env.setProperty("GOOGLE_API_KEY", "real-key");
        assertThat(new EnvApiKeyResolver(env).geminiKey()).contains("real-key");
        env.setProperty("API_KEY", "second");
        assertThat(new EnvApiKeyResolver(env).geminiKey()).contains("second");
        env.setProperty("GEMINI_API_KEY", "first");
        assertThat(new EnvApiKeyResolver(env).geminiKey()).contains("first");
    }
}
