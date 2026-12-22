package dev.abandoned.aigame.game.js;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/**
 * 원본 TypeScript 게임 로직 이식용 JavaScript 의미론 헬퍼.
 * 클라이언트가 임의 JSON 을 보내고 TS 코드가 JS 동적 동작(템플릿 리터럴 변환, truthiness, || 기본값, undefined 와 null 구분,
 * JSON.stringify)에 의존하므로 동일하게 재현한다.
 *
 * <ul>
 *   <li>undefined = Java null 또는 Jackson {@link MissingNode}, null = Jackson NullNode.</li>
 *   <li>{@link #get} 은 obj.key (undefined/null 이면 {@link JsTypeError}), {@link #getOpt} 은 obj?.key 에 대응.</li>
 * </ul>
 */
public final class Js {
    private Js() {}

    // ------------------------------------------------------------------ 속성 접근

    /**
     * [1] JS undefined 판정 (Java null 또는 MissingNode)
     */
    public static boolean isUndefined(JsonNode n) {
        return n == null || n.isMissingNode();
    }

    /**
     * [2] JS undefined 또는 null 판정
     */
    public static boolean isNullish(JsonNode n) {
        return isUndefined(n) || n.isNull();
    }

    /**
     * [3] obj.key 속성 조회
     *
     * <p>객체가 아닌 값은 undefined 반환.
     *
     * @throws JsTypeError obj 가 undefined 또는 null 일 때 발생
     */
    public static JsonNode get(JsonNode obj, String key) {
        if (isNullish(obj)) {
            throw new JsTypeError("Cannot read properties of " + (isUndefined(obj) ? "undefined" : "null") + " (reading '" + key + "')");
        }
        return getOpt(obj, key);
    }

    /**
     * [4] obj?.key 옵셔널 속성 조회
     *
     * <p>obj 가 nullish, 비객체, 키 없음이면 undefined(MissingNode) 반환.
     */
    public static JsonNode getOpt(JsonNode obj, String key) {
        if (isNullish(obj) || !obj.isObject()) return MissingNode.getInstance();
        JsonNode v = obj.get(key);
        return v == null ? MissingNode.getInstance() : v;
    }

    // ------------------------------------------------------------------ truthiness / 연산자

    /**
     * [5] JSON 값의 JS truthiness 판정
     *
     * <p>undefined, null, false, 0, NaN, 빈 문자열은 falsy. 객체와 배열은 truthy.
     */
    public static boolean truthy(JsonNode n) {
        if (isNullish(n)) return false;
        if (n.isBoolean()) return n.asBoolean();
        if (n.isNumber()) {
            double d = n.doubleValue();
            return d != 0 && !Double.isNaN(d);
        }
        if (n.isString()) return !n.asString().isEmpty();
        return true;
    }

    /**
     * [6] 문자열 truthiness 판정 (null 은 undefined 취급, 빈 문자열은 falsy)
     */
    public static boolean truthy(String s) {
        return s != null && !s.isEmpty();
    }

    /**
     * [7] Boolean truthiness 판정 (null 은 falsy)
     */
    public static boolean truthy(Boolean b) {
        return b != null && b;
    }

    /**
     * [8] a || b 대응: a 가 truthy 면 a, 아니면 b 반환
     */
    public static JsonNode or(JsonNode a, JsonNode b) {
        return truthy(a) ? a : b;
    }

    /**
     * [9] n === "literal" 대응: 문자열 값이 리터럴과 같은지 판정
     */
    public static boolean isString(JsonNode n, String literal) {
        return n != null && n.isString() && n.asString().equals(literal);
    }

    // ------------------------------------------------------------------ 문자열 변환

    /**
     * [10] 템플릿 리터럴 변환 대응 String(value)
     *
     * <p>undefined 는 "undefined", null 은 "null", 숫자는 JS 표기, 배열은 쉼표 결합(null/undefined 요소는 빈 문자열),
     * 객체는 "[object Object]".
     */
    public static String str(JsonNode n) {
        if (isUndefined(n)) return "undefined";
        if (n.isNull()) return "null";
        if (n.isString()) return n.asString();
        if (n.isBoolean()) return n.asBoolean() ? "true" : "false";
        if (n.isNumber()) return numberToString(n.doubleValue());
        if (n.isArray()) return join(n, ",");
        return "[object Object]";
    }

    /**
     * [11] Java 문자열의 템플릿 리터럴 변환 (null 은 undefined 로 출력)
     */
    public static String str(String s) {
        return s == null ? "undefined" : s;
    }

    /**
     * [12] array.join(sep) 대응: null/undefined 요소는 빈 문자열로 결합
     */
    public static String join(JsonNode array, String sep) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (JsonNode e : array) {
            if (!first) sb.append(sep);
            first = false;
            sb.append(isNullish(e) ? "" : str(e));
        }
        return sb.toString();
    }

    public static String join(List<String> parts, String sep) {
        return String.join(sep, parts);
    }

    // ------------------------------------------------------------------ 숫자 표기

    /**
     * [13] JS Number.prototype.toString() (10진수) 재현
     *
     * <p>NaN, Infinity, 지수 표기 전환 경계(자리수 21, 소수 -6)를 JS 규칙과 동일하게 유지할 것.
     */
    public static String numberToString(double d) {
        if (Double.isNaN(d)) return "NaN";
        if (Double.isInfinite(d)) return d > 0 ? "Infinity" : "-Infinity";
        if (d == 0) return "0";
        String sign = d < 0 ? "-" : "";
        BigDecimal bd = shortestDigits(Math.abs(d));
        String digits = bd.unscaledValue().toString();
        int k = digits.length();
        int n = k - bd.scale(); // value = 0.digits * 10^n
        String r;
        if (k <= n && n <= 21) {
            r = digits + "0".repeat(n - k);
        } else if (0 < n && n <= 21) {
            r = digits.substring(0, n) + "." + digits.substring(n);
        } else if (-6 < n && n <= 0) {
            r = "0." + "0".repeat(-n) + digits;
        } else {
            int e = n - 1;
            String es = (e < 0 ? "-" : "+") + Math.abs(e);
            r = (k == 1 ? digits : digits.charAt(0) + "." + digits.substring(1)) + "e" + es;
        }
        return sign + r;
    }

    /**
     * [14] 원래 double 로 복원되는 최단 10진수 계산 (a 는 양수)
     *
     * <p>Double.toString 도 최단이지만 항상 2자리를 내보내 4.9E-324 처럼 JS 의 5e-324 와 달라질 수 있으므로 1자리 후보를 따로 검사.
     */
    private static BigDecimal shortestDigits(double a) {
        BigDecimal bd = new BigDecimal(Double.toString(a)).stripTrailingZeros();
        if (bd.precision() == 2) {
            BigDecimal one = bd.round(new java.math.MathContext(1, java.math.RoundingMode.HALF_EVEN));
            if (Double.parseDouble(one.toString()) == a) return one.stripTrailingZeros();
        }
        return bd;
    }

    // ------------------------------------------------------------------ JSON.stringify

    /**
     * [15] JSON.stringify(value, null, indent) 재현
     *
     * <p>JS 와 동일한 서식, 속성 순서 유지.
     */
    public static String stringify(JsonNode value, int indent) {
        StringBuilder sb = new StringBuilder();
        write(sb, value, indent, 0);
        return sb.toString();
    }

    /**
     * [16] stringify 재귀 직렬화
     *
     * <p>NaN, Infinity 는 null, 빈 배열/객체는 한 줄 표기 (JS 동작).
     */
    private static void write(StringBuilder sb, JsonNode n, int indent, int depth) {
        if (isNullish(n)) {
            sb.append("null");
        } else if (n.isBoolean()) {
            sb.append(n.asBoolean());
        } else if (n.isNumber()) {
            double d = n.doubleValue();
            sb.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : numberToString(d));
        } else if (n.isString()) {
            quote(sb, n.asString());
        } else if (n.isArray()) {
            if (n.size() == 0) {
                sb.append("[]");
                return;
            }
            sb.append('[');
            boolean first = true;
            for (JsonNode e : n) {
                if (!first) sb.append(',');
                first = false;
                newline(sb, indent, depth + 1);
                write(sb, e, indent, depth + 1);
            }
            newline(sb, indent, depth);
            sb.append(']');
        } else {
            List<Map.Entry<String, JsonNode>> entries = orderedProperties(n);
            if (entries.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, JsonNode> en : entries) {
                if (!first) sb.append(',');
                first = false;
                newline(sb, indent, depth + 1);
                quote(sb, en.getKey());
                sb.append(indent > 0 ? ": " : ":");
                write(sb, en.getValue(), indent, depth + 1);
            }
            newline(sb, indent, depth);
            sb.append('}');
        }
    }

    /**
     * [17] indent 가 양수일 때만 줄바꿈과 깊이별 들여쓰기 추가
     */
    private static void newline(StringBuilder sb, int indent, int depth) {
        if (indent <= 0) return;
        sb.append('\n').append(" ".repeat(indent * depth));
    }

    /**
     * [18] JS 순서로 객체 속성 정렬
     *
     * <p>배열 인덱스 키는 숫자 오름차순으로 먼저, 나머지는 삽입 순서.
     */
    public static List<Map.Entry<String, JsonNode>> orderedProperties(JsonNode obj) {
        List<Map.Entry<String, JsonNode>> indexKeys = new ArrayList<>();
        List<Map.Entry<String, JsonNode>> others = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : obj.properties()) {
            (isArrayIndex(e.getKey()) ? indexKeys : others).add(e);
        }
        indexKeys.sort((a, b) -> Long.compare(Long.parseLong(a.getKey()), Long.parseLong(b.getKey())));
        indexKeys.addAll(others);
        return indexKeys;
    }

    private static final Pattern ARRAY_INDEX = Pattern.compile("0|[1-9][0-9]{0,9}");

    /**
     * [19] 배열 인덱스 키 판정 (0 이상 4294967294 이하 정수 문자열)
     */
    private static boolean isArrayIndex(String k) {
        return ARRAY_INDEX.matcher(k).matches() && Long.parseLong(k) <= 4294967294L;
    }

    /**
     * [20] JSON.stringify 방식 문자열 인용
     *
     * <p>제어문자와 짝 없는 서로게이트는 이스케이프 (well-formed 규칙).
     */
    public static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        sb.append(c).append(s.charAt(++i));
                    } else if (Character.isSurrogate(c)) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------ 기타 문자열 헬퍼

    private static final Pattern HTML_TAG = Pattern.compile("<[^>]*>?");

    /**
     * [21] HTML 유사 태그 제거 (서사 로그용, JS 원본의 정규식 replace 대응)
     */
    public static String stripTags(String s) {
        return HTML_TAG.matcher(s).replaceAll("");
    }

    /**
     * [22] 문자열 값 강제 반환
     *
     * <p>비문자열에 String 메서드를 호출했을 때의 TypeError 를 재현.
     *
     * @param what 오류 메시지에 쓸 대상 이름
     * @throws JsTypeError 문자열이 아닐 때 발생
     */
    public static String requireString(JsonNode n, String what) {
        if (n == null || !n.isString()) throw new JsTypeError(what + " is not a string");
        return n.asString();
    }
}
