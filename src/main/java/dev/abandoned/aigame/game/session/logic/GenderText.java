package dev.abandoned.aigame.game.session.logic;

import java.util.Locale;

/** 성별 문구 판정. 한국어와 영어 설정 파일, 직접 입력한 값을 같은 규칙으로 읽는다. */
public final class GenderText {
    private GenderText() {
    }

    /**
     * [2] 게임 언어의 성별 표기로 바꾼다 (한국어 게임은 입력 그대로, 일본어는 男性, 女性, その他)
     *
     * 화면의 선택값은 한국어(남성, 여성, 기타)로 오므로 한국어가 아닌 게임은 그 언어의 표기(Male, Female, Other)로 저장해 프롬프트와 화면에 한글이 나가지 않게 한다.
     * 이미 영어이거나 직접 입력한 다른 값은 그대로 둔다.
     */
    public static String localize(String gender, String lang) {
        if (gender == null || lang == null || "ko".equals(lang)) return gender;
        String[] labels = "ja".equals(lang) ? new String[] {"男性", "女性", "その他"} : new String[] {"Male", "Female", "Other"};
        return switch (gender.trim().toLowerCase(Locale.ROOT)) {
            case "남성", "남자", "male", "男性", "男" -> labels[0];
            case "여성", "여자", "female", "女性", "女" -> labels[1];
            case "기타", "other", "その他", "他" -> labels[2];
            default -> gender;
        };
    }

    /**
     * [1] 여성 여부 (여성, 여자, Female, female 계열)
     *
     * @param gender 성별 문구 (null 이면 false)
     */
    public static boolean isFemale(String gender) {
        if (gender == null) return false;
        String g = gender.trim().toLowerCase(Locale.ROOT);
        return g.equals("여성") || g.equals("여자") || g.equals("female") || g.equals("女性") || g.equals("女");
    }
}
