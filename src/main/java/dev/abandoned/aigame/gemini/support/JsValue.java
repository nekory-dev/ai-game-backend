package dev.abandoned.aigame.gemini.support;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.LongNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * Jackson 노드에 JS 의미론(truthy, String(), Number(), trim, \s 등)을 재현하는 유틸.
 *
 * 원본 Node 백엔드가 클라이언트/모델의 타입 없는 JSON 을 그대로 다뤘으므로 자바 이식도 JsonNode 를 유지하고 JS 규칙을 흉내 낸다.
 * JSON undefined 는 없는 속성 / {@code MissingNode} 로 표현하며, 호출자가 {@code null} 을 넘겨도 undefined 로 취급.
 */
public final class JsValue {
    private JsValue() {}

    public static final JsonNodeFactory F = JsonNodeFactory.instance;

    /** JS {@code \s} 에 해당하고 {@code String.prototype.trim} 이 제거하는 문자 집합 (정규식 대괄호 내부용). */
    public static final String WS_CLASS_BODY =
            "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
    /** JS {@code \s} 의 자바 정규식 조각. */
    public static final String S = "[" + WS_CLASS_BODY + "]";
    /** JS {@code .} 대응 (줄 종결 문자 제외, UTF-16 단위 한 글자). */
    public static final String DOT = "[^\\n\\r\\u2028\\u2029]";

    /** JS 원본이 TypeError 를 던지는 지점에서 던지는 예외. 원본의 같은 try/catch 에서 잡히는 것을 전제. */
    public static final class JsTypeError extends RuntimeException {
        public JsTypeError(String message) { super(message); }
    }

    /** [1] JS 공백 문자 판정 ({@code \s} / trim 대상) */
    public static boolean isJsWhitespace(char c) {
        return c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r' || c == ' ' || c == 0xA0 || c == 0x1680
                || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
                || c == 0x3000 || c == 0xFEFF;
    }

    /** [2] JS {@code String.prototype.trim} 재현 (자바 trim/strip 과 대상 문자가 다름) */
    public static String trim(String s) {
        int a = 0, b = s.length();
        while (a < b && isJsWhitespace(s.charAt(a))) a++;
        while (b > a && isJsWhitespace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    public static Pattern re(String regex, int flags) { return Pattern.compile(regex, flags); }
    public static Pattern re(String regex) { return Pattern.compile(regex); }

    // ---------------------------------------------------------------- undefined / null / truthiness

    /** [3] JS undefined 판정 (null 또는 MissingNode) */
    public static boolean undefined(JsonNode n) { return n == null || n.isMissingNode(); }

    /** [4] null 을 MissingNode 로 치환 */
    public static JsonNode orMissing(JsonNode n) { return n == null ? tools.jackson.databind.node.MissingNode.getInstance() : n; }

    /** [5] JS truthy 판정 (undefined/null/false/0/NaN/빈 문자열은 false, 배열과 객체는 항상 true) */
    public static boolean truthy(JsonNode n) {
        if (undefined(n) || n.isNull()) return false;
        if (n.isBoolean()) return n.booleanValue();
        if (n.isNumber()) { double d = n.doubleValue(); return d != 0 && !Double.isNaN(d); }
        if (n.isString()) return !n.stringValue().isEmpty();
        return true; // arrays and objects
    }

    /**
     * [6] JS 속성 접근 {@code obj.key} 재현
     *
     * @return obj 가 객체가 아니면 undefined
     * @throws JsTypeError obj 가 undefined/null 일 때 발생
     */
    public static JsonNode get(JsonNode obj, String key) {
        if (undefined(obj) || obj.isNull()) {
            throw new JsTypeError("Cannot read properties of " + (undefined(obj) ? "undefined" : "null") + " (reading '" + key + "')");
        }
        return obj.isObject() ? orMissing(obj.get(key)) : tools.jackson.databind.node.MissingNode.getInstance();
    }

    /** [7] JS 옵셔널 체이닝 {@code obj?.key} 재현 (obj 가 undefined/null 이면 undefined) */
    public static JsonNode opt(JsonNode obj, String key) {
        if (undefined(obj) || obj.isNull()) return tools.jackson.databind.node.MissingNode.getInstance();
        return obj.isObject() ? orMissing(obj.get(key)) : tools.jackson.databind.node.MissingNode.getInstance();
    }

    /** [8] JS {@code a || b || c} 재현 (첫 truthy 값 반환, 없으면 마지막 값) */
    public static JsonNode or(JsonNode... xs) {
        for (int i = 0; i < xs.length - 1; i++) if (truthy(xs[i])) return xs[i];
        return xs[xs.length - 1];
    }

    // ---------------------------------------------------------------- strings

    /** [9] 문자열 노드 판정 (null 안전) */
    public static boolean isString(JsonNode n) { return n != null && n.isString(); }

    /** [10] JS {@code String(value)} / 템플릿 리터럴 보간 재현 (배열은 쉼표 결합, 객체는 [object Object]) */
    public static String str(JsonNode n) {
        if (undefined(n)) return "undefined";
        if (n.isNull()) return "null";
        if (n.isString()) return n.stringValue();
        if (n.isBoolean()) return n.booleanValue() ? "true" : "false";
        if (n.isNumber()) return numberToString(n);
        if (n.isArray()) {
            StringBuilder sb = new StringBuilder();
            boolean first = true;
            for (JsonNode e : n) {
                if (!first) sb.append(',');
                first = false;
                sb.append((undefined(e) || e.isNull()) ? "" : str(e));
            }
            return sb.toString();
        }
        return "[object Object]";
    }

    /** [11] 숫자 노드의 JS 문자열 변환 (정수형은 그대로, 실수는 JS 규칙) */
    public static String numberToString(JsonNode n) {
        Number v = n.numberValue();
        if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) return v.toString();
        if (v instanceof BigInteger bi) return bi.toString();
        return numberToString(n.doubleValue());
    }

    /** [12] JS {@code Number::toString(10)} 재현 (최단 표현 자릿수, 지수 표기 전환 경계 포함) */
    public static String numberToString(double d) {
        if (Double.isNaN(d)) return "NaN";
        if (Double.isInfinite(d)) return d > 0 ? "Infinity" : "-Infinity";
        if (d == 0) return "0";
        boolean neg = d < 0;
        double a = Math.abs(d);
        BigDecimal bd = new BigDecimal(Double.toString(a)).stripTrailingZeros(); // shortest repr digits
        String digits = bd.unscaledValue().toString();
        int k = digits.length();
        int n = k - bd.scale(); // value = 0.digits * 10^n
        StringBuilder sb = new StringBuilder();
        if (k <= n && n <= 21) {
            sb.append(digits).append("0".repeat(n - k));
        } else if (0 < n && n <= 21) {
            sb.append(digits, 0, n).append('.').append(digits.substring(n));
        } else if (-6 < n && n <= 0) {
            sb.append("0.").append("0".repeat(-n)).append(digits);
        } else {
            int e = n - 1;
            String es = (e < 0 ? "-" : "+") + Math.abs(e);
            if (k == 1) sb.append(digits).append('e').append(es);
            else sb.append(digits.charAt(0)).append('.').append(digits.substring(1)).append('e').append(es);
        }
        return (neg ? "-" : "") + sb;
    }

    // ---------------------------------------------------------------- numbers

    /** [13] JS {@code Number(value)} 재현 (변환 불가면 NaN, null 은 0, 한 원소 배열은 그 원소 기준) */
    public static double toNumber(JsonNode n) {
        if (undefined(n)) return Double.NaN;
        if (n.isNull()) return 0;
        if (n.isNumber()) return n.doubleValue();
        if (n.isBoolean()) return n.booleanValue() ? 1 : 0;
        if (n.isString()) return stringToNumber(n.stringValue());
        if (n.isArray()) {
            if (n.size() == 0) return 0;
            if (n.size() == 1) return toNumber(n.get(0).isNull() ? StringNode.valueOf("") : n.get(0));
        }
        return Double.NaN;
    }

    /** [14] 문자열의 JS 숫자 변환 (공백 제거 후 10진/16진/8진/2진/Infinity 인식, 빈 문자열은 0, 그 외 NaN) */
    public static double stringToNumber(String raw) {
        String s = trim(raw);
        if (s.isEmpty()) return 0;
        try {
            if (s.matches("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")) return Double.parseDouble(s);
            if (s.matches("0[xX][0-9a-fA-F]+")) return new BigInteger(s.substring(2), 16).doubleValue();
            if (s.matches("0[oO][0-7]+")) return new BigInteger(s.substring(2), 8).doubleValue();
            if (s.matches("0[bB][01]+")) return new BigInteger(s.substring(2), 2).doubleValue();
            if (s.equals("Infinity") || s.equals("+Infinity")) return Double.POSITIVE_INFINITY;
            if (s.equals("-Infinity")) return Double.NEGATIVE_INFINITY;
        } catch (NumberFormatException ignored) { }
        return Double.NaN;
    }

    /** [15] 숫자의 JSON 노드 변환. JS 동작 재현 (JSON.stringify 처럼 NaN/Infinity 는 null, 정수값은 정수 노드). */
    public static JsonNode num(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return NullNode.getInstance();
        if (d == Math.rint(d) && Math.abs(d) < 9.0e15) return LongNode.valueOf((long) d);
        return DoubleNode.valueOf(d);
    }

    // ---------------------------------------------------------------- equality

    /** [16] JS {@code ===} 재현 (객체/배열은 동일 인스턴스 비교) */
    public static boolean strictEq(JsonNode a, JsonNode b) {
        boolean ua = undefined(a), ub = undefined(b);
        if (ua || ub) return ua && ub;
        if (a.isNull() || b.isNull()) return a.isNull() && b.isNull();
        if (a.isNumber() && b.isNumber()) return a.doubleValue() == b.doubleValue();
        if (a.isString() && b.isString()) return a.stringValue().equals(b.stringValue());
        if (a.isBoolean() && b.isBoolean()) return a.booleanValue() == b.booleanValue();
        return a == b;
    }

    /** [17] 노드와 문자열의 JS {@code ===} 비교 */
    public static boolean strictEq(JsonNode a, String s) { return a != null && a.isString() && a.stringValue().equals(s); }

    /**
     * [18] JS {@code Array.prototype.includes} 재현 (SameValueZero: NaN 끼리 같음)
     *
     * @throws JsTypeError arr 가 배열이 아니면 발생
     */
    public static boolean includes(JsonNode arr, JsonNode v) {
        if (!arr.isArray()) throw new JsTypeError("includes is not a function");
        for (JsonNode e : arr) if (strictEq(e, v) || (e.isNumber() && v.isNumber() && Double.isNaN(e.doubleValue()) && Double.isNaN(v.doubleValue()))) return true;
        return false;
    }

    // ---------------------------------------------------------------- arrays / objects

    /**
     * [19] JS {@code x || []} 후 순회 재현
     *
     * @param what 오류 메시지에 쓸 대상 이름
     * @return falsy 면 빈 목록, 배열이면 그대로
     * @throws JsTypeError 배열이 아닌 truthy 값이면 발생
     */
    public static Iterable<JsonNode> arrOrEmpty(JsonNode n, String what) {
        if (!truthy(n)) return java.util.List.of();
        if (n.isArray()) return n;
        throw new JsTypeError(what + " is not iterable");
    }

    /**
     * [20] 배열 노드 강제 변환
     *
     * @param method 오류 메시지에 쓸 호출 메서드 이름
     * @throws JsTypeError 배열이 아니면 발생
     */
    public static ArrayNode requireArray(JsonNode n, String method) {
        if (n == null || !n.isArray()) {
            throw new JsTypeError("Cannot read properties of " + (undefined(n) ? "undefined" : n.isNull() ? "null" : "a non-array value")
                    + " (reading '" + method + "')");
        }
        return (ArrayNode) n;
    }

    /** [21] JS 객체 전개 {@code {...source}} 를 새 객체로 재현 (객체가 아니면 빈 객체) */
    public static ObjectNode spreadCopy(JsonNode source) {
        ObjectNode out = F.objectNode();
        spreadInto(out, source);
        return out;
    }

    /** [22] source 의 속성을 target 에 덮어쓰기 (객체가 아니면 무시) */
    public static void spreadInto(ObjectNode target, JsonNode source) {
        if (source != null && source.isObject()) {
            for (var e : source.properties()) target.set(e.getKey(), e.getValue());
        }
    }

    /** [23] 값 설정 (undefined 이면 키 제거: JSON.stringify 가 undefined 를 생략하는 동작 재현) */
    public static void put(ObjectNode o, String key, JsonNode value) {
        if (undefined(value)) o.remove(key); else o.set(key, value);
    }

    public static ObjectNode obj() { return F.objectNode(); }

    // ---------------------------------------------------------------- string.replace

    /** [24] JS replace 치환 문자열 전개 ($$, $&, $`, $' 지원, 캡처 그룹 없는 매치 전제) */
    public static String expandReplacement(String template, String input, int start, int end) {
        if (template.indexOf('$') < 0) return template;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c == '$' && i + 1 < template.length()) {
                char d = template.charAt(i + 1);
                if (d == '$') { sb.append('$'); i++; continue; }
                if (d == '&') { sb.append(input, start, end); i++; continue; }
                if (d == '`') { sb.append(input, 0, start); i++; continue; }
                if (d == '\'') { sb.append(input.substring(end)); i++; continue; }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /**
     * [25] 토큰 전체 치환
     *
     * TS 원본: {@code input.replace(/{{PLAYER_NAME}}/g, replacement)}. 치환 문자열의 {@code $} 패턴은 JS 규칙대로 전개.
     */
    public static String replaceAllLiteral(String input, String token, String replacement) {
        Matcher m = Pattern.compile(Pattern.quote(token)).matcher(input);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(input, last, m.start()).append(expandReplacement(replacement, input, m.start(), m.end()));
            last = m.end();
        }
        return sb.append(input, last, input.length()).toString();
    }

    public static StringNode text(String s) { return StringNode.valueOf(s); }
}
