package dev.abandoned.aigame.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.abandoned.aigame.game.js.Js;
import dev.abandoned.aigame.game.js.JsTypeError;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/** Js 유틸이 JavaScript 의 변환 규칙(숫자 문자열화, 템플릿 리터럴, truthy, 프로퍼티 접근, JSON.stringify, 태그 제거)을 따르는지 검증. */
class JsTest {
    private static final JsonMapper M = JsonMapper.builder().build();

    private static JsonNode j(String json) {
        return M.readTree(json);
    }

    /** [1] Number 문자열화 규칙(지수 표기, -0, 정밀도 한계) 일치 검증 */
    @Test
    void numberToStringMatchesJs() {
        assertEquals("0", Js.numberToString(-0.0));
        assertEquals("100", Js.numberToString(100.0));
        assertEquals("1.5", Js.numberToString(1.5));
        assertEquals("0.1", Js.numberToString(0.1));
        assertEquals("1e+21", Js.numberToString(1e21));
        assertEquals("100000000000000000000", Js.numberToString(1e20));
        assertEquals("1e-7", Js.numberToString(1e-7));
        assertEquals("0.000001", Js.numberToString(1e-6));
        assertEquals("123456789012345680000", Js.numberToString(123456789012345680000.0));
        assertEquals("1.7976931348623157e+308", Js.numberToString(Double.MAX_VALUE));
        assertEquals("5e-324", Js.numberToString(Double.MIN_VALUE));
        assertEquals("-12.25", Js.numberToString(-12.25));
        assertEquals("9007199254740992", Js.numberToString(9007199254740993.0));
    }

    /** [2] 템플릿 리터럴 문자열 변환(undefined, null, 배열, 객체) 일치 검증 */
    @Test
    void templateLiteralConversion() {
        assertEquals("undefined", Js.str((JsonNode) null));
        assertEquals("undefined", Js.str(MissingNode.getInstance()));
        assertEquals("null", Js.str(j("null")));
        assertEquals("1,,2,3", Js.str(j("[1,null,[2,3]]")));
        assertEquals("[object Object]", Js.str(j("{}")));
        assertEquals("true", Js.str(j("true")));
        assertEquals("22", Js.str(j("22.0")));
    }

    /** [3] truthy 판정과 || 연산 결과 일치 검증 */
    @Test
    void truthinessAndOr() {
        assertFalse(Js.truthy(j("0")));
        assertFalse(Js.truthy(j("\"\"")));
        assertFalse(Js.truthy(j("null")));
        assertFalse(Js.truthy((JsonNode) null));
        assertTrue(Js.truthy(j("{}")));
        assertTrue(Js.truthy(j("[]")));
        assertTrue(Js.truthy(j("\"0\"")));
        assertEquals(j("5"), Js.or(j("0"), j("5")));
    }

    /** [4] null 대상 프로퍼티 접근 시 JsTypeError, 그 외 누락 처리 검증 */
    @Test
    void propertyAccess() {
        assertThrows(JsTypeError.class, () -> Js.get(null, "x"));
        assertThrows(JsTypeError.class, () -> Js.get(j("null"), "x"));
        assertTrue(Js.getOpt(j("null"), "x").isMissingNode());
        assertTrue(Js.get(j("\"str\""), "x").isMissingNode());
        assertEquals("1", Js.str(Js.get(j("{\"x\":1}"), "x")));
    }

    /** [5] JSON.stringify 들여쓰기, 키 순서(정수형 키 우선), 제어문자 이스케이프 일치 검증 */
    @Test
    void stringifyMatchesJsFormatAndOrder() {
        assertEquals("{}", Js.stringify(j("{}"), 2));
        assertEquals("[]", Js.stringify(j("[]"), 2));
        assertEquals("{\n  \"2\": 1,\n  \"10\": 2,\n  \"b\": [\n    1,\n    {}\n  ]\n}", Js.stringify(j("{\"b\":[1,{}],\"10\":2,\"2\":1}"), 2));
        assertEquals("\"\\u0001\\n\u007f \"", Js.stringify(j("\"\\u0001\\n\\u007f\\u2028\""), 2));
    }

    /** [6] 정규식 기반 태그 제거 결과 일치 검증 (닫히지 않은 태그 포함) */
    @Test
    void stripTagsMatchesRegex() {
        assertEquals("a b  c broken ", Js.stripTags("<b>a</b> b <br/> c broken <tag"));
    }
}
