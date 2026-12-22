package dev.abandoned.aigame.game.session.logic;

import java.util.List;

/**
 * 일본어 관계 서술문의 호감도 키워드. 일본어는 단어 사이에 공백이 없어 한국어처럼 부분 문자열로 찾는다.
 * 키워드가 다른 낱말에 섞이는 경우(예: 素敵 안의 敵)는 먼저 걸러 낸다.
 */
public final class RelationKeywordsJa {

    private RelationKeywordsJa() {
    }

    private static final List<String> POSITIVE = List.of("友達", "友人", "仲間", "味方", "信頼", "恋人", "好意", "憧れ", "恩人", "相棒", "パートナー", "大切",
            "家族", "師匠", "弟子", "愛", "忠誠", "従う", "主人", "腹心", "慕");
    private static final List<String> NEGATIVE = List.of("敵", "仇", "憎", "嫌い", "ライバル", "警戒", "対立", "嫌悪", "クズ", "裏切り", "ターゲット", "恨み",
            "因縁", "不信", "殺そうと", "宿敵", "血で償わせ");
    private static final List<String> VERY_NEGATIVE = List.of("宿敵", "仇", "殺そうと", "血で償わせ");
    private static final List<String> LOYAL = List.of("主人", "忠誠", "腹心", "協力者");
    private static final List<String> DEEP = List.of("恋人", "特別", "大切", "家族", "愛");
    private static final List<String> DEBT = List.of("恩人", "命を救", "借りがある");

    /** 다른 낱말 안에 키워드가 들어 있는 경우를 지운다 (素敵 = 멋지다) */
    private static String cleaned(String text) {
        return text.replace("素敵", "");
    }

    private static boolean any(List<String> words, String text) {
        for (String w : words) if (text.contains(w)) return true;
        return false;
    }

    /**
     * [1] 관계 서술문 구간의 호감도 추정 (한국어와 같은 구간: -800, -300, 0, 300, 500, 600, 800)
     *
     * @param loyalTier true 면 충성 계열(600)을 따로 구분 (이름 앞뒤 구간을 읽는 시작 호감도용), false 면 없음 (승급 인물용)
     */
    public static int affinity(String segment, boolean loyalTier) {
        String text = cleaned(segment);
        if (any(NEGATIVE, text)) return any(VERY_NEGATIVE, text) ? -800 : -300;
        if (!any(POSITIVE, text)) return 0;
        if (any(DEEP, text)) return 800;
        if (!loyalTier && any(DEBT, text)) return 500;
        if (loyalTier && any(LOYAL, text)) return 600;
        return 300;
    }
}
