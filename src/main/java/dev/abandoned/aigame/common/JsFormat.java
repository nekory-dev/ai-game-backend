package dev.abandoned.aigame.common;

import java.math.BigDecimal;

/** JavaScript JSON.stringify 의 문자열/숫자 출력 재현 (크기 휴리스틱 계산용). 원본과 글자 수가 같아야 함. */
public final class JsFormat {
    private JsFormat() {}

    /**
     * [1] Number.prototype.toString 재현 (유한 double 한정)
     *
     * 정수는 1e21 미만까지 평문, 1e-6 미만 또는 1e21 이상은 지수 표기 (1e-7, 1.5e+21).
     *
     * @param d 변환 대상 (NaN, 무한대 제외)
     * @return JS 와 동일한 숫자 문자열
     */
    public static String number(double d) {
        if (d == 0) return "0";
        if (d == Math.rint(d) && Math.abs(d) < 1e21) return new BigDecimal(d).toBigInteger().toString();
        double abs = Math.abs(d);
        if (abs >= 1e-6 && abs < 1e21) return new BigDecimal(Double.toString(d)).stripTrailingZeros().toPlainString();
        // 지수 표기: 1e-7, 1.5e+21
        BigDecimal bd = new BigDecimal(Double.toString(d)).stripTrailingZeros();
        String digits = bd.unscaledValue().abs().toString();
        int exp = digits.length() - 1 - bd.scale();
        String mant = digits.length() > 1 ? digits.charAt(0) + "." + digits.substring(1) : digits;
        return (d < 0 ? "-" : "") + mant + "e" + (exp >= 0 ? "+" : "-") + Math.abs(exp);
    }

    /**
     * [2] JSON.stringify(string) 재현 (well-formed)
     *
     * 제어 문자와 짝 없는 서로게이트는 이스케이프, 짝이 맞는 서로게이트는 그대로 유지.
     *
     * @param s 따옴표로 감쌀 문자열
     * @return 이스케이프된 JSON 문자열 리터럴
     */
    public static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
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
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        sb.append(c).append(s.charAt(++i));
                    } else if (Character.isSurrogate(c)) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }
}
