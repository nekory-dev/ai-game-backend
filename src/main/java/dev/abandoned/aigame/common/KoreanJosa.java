package dev.abandoned.aigame.common;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 한국어 조사 자동 선택. 문구 파일에는 "{name}을(를)" 처럼 쓰고, 이름을 치환한 뒤 앞 글자의 받침에 맞춰 하나만 남긴다.
 * 지원: 을(를), 은(는), 이(가), 과(와), 으로(로), 이라(라). 괄호 앞 순서와 상관없이 같은 조사 쌍이면 처리한다.
 */
public final class KoreanJosa {
    private KoreanJosa() {}

    /** 앞 글자 1개 + 조사 쌍 */
    private static final Pattern PAIR = Pattern.compile(
            "(\\S)(을\\(를\\)|를\\(을\\)|은\\(는\\)|는\\(은\\)|이\\(가\\)|가\\(이\\)|과\\(와\\)|와\\(과\\)|으로\\(로\\)|로\\(으로\\)|이라\\(라\\)|라\\(이라\\))");

    /**
     * [1] 문장 안의 조사 쌍을 앞 글자의 받침에 맞춰 확정
     *
     * @param text 이름이 이미 치환된 문장 (null 이면 null)
     * @return 조사 쌍이 확정된 문장. 쌍이 없으면 그대로
     */
    public static String resolve(String text) {
        if (text == null || text.indexOf('(') < 0) return text;
        Matcher m = PAIR.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            char prev = effectivePrev(text, m.start(1));
            String pair = m.group(2);
            String base = pair.substring(0, pair.indexOf('('));
            String inner = pair.substring(pair.indexOf('(') + 1, pair.length() - 1);
            boolean first = isFirstForm(base);
            String withBatchim = first ? base : inner;
            String without = first ? inner : base;
            boolean rieul = base.startsWith("으로") || base.equals("로") || inner.equals("으로") || inner.equals("로");
            String chosen = hasBatchim(prev, rieul) ? withBatchim : without;
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + chosen));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** 이름 뒤에 붙은 별칭 괄호 "홍길동 (별칭)" 은 건너뛰고 괄호 앞 이름의 마지막 글자로 받침을 판정 */
    private static char effectivePrev(String text, int idx) {
        char c = text.charAt(idx);
        if (c != ')') return c;
        int open = text.lastIndexOf('(', idx);
        int i = open - 1;
        while (i >= 0 && text.charAt(i) == ' ') i--;
        return open > 0 && i >= 0 ? effectivePrev(text, i) : c;
    }

    /** "을, 은, 이, 과, 으로, 이라" 처럼 받침 뒤에 오는 형태가 괄호 밖에 있는지 */
    private static boolean isFirstForm(String base) {
        return base.equals("을") || base.equals("은") || base.equals("이") || base.equals("과") || base.equals("으로") || base.equals("이라");
    }

    /**
     * [2] 받침 판정. 한글 음절은 종성 유무, 으로/로 는 ㄹ 받침을 받침 없음으로 취급.
     * 한글이 아닌 글자는 영어 이름 발음을 어림한 규칙(l, m, n, k, p, t, g 로 끝나면 받침 있음)과 숫자(0,1,3,6,7,8)를 쓴다.
     */
    static boolean hasBatchim(char c, boolean rieulCountsAsNone) {
        if (c >= 0xAC00 && c <= 0xD7A3) {
            int jong = (c - 0xAC00) % 28;
            if (jong == 0) return false;
            return !(rieulCountsAsNone && jong == 8);
        }
        char lower = Character.toLowerCase(c);
        if (lower >= 'a' && lower <= 'z') return "lmnkptg".indexOf(lower) >= 0;
        if (c >= '0' && c <= '9') return "013678".indexOf(c) >= 0;
        return false;
    }
}
