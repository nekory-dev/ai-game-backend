package dev.abandoned.aigame.view;

import java.util.Locale;

/**
 * 인물 상태 문자열 해석. 화면이 문자열을 직접 비교하지 않도록 서버가 한 번만 판정해 구조화된 필드로 내려준다.
 */
public final class StatusText {

    private StatusText() {
    }

    /**
     * [1] 사망 여부 판정 (한국어 사망, 영어 dead/deceased 표기를 모두 인정)
     *
     * @param status 인물 상태 문자열 (null 허용)
     * @return 사망 표기가 포함되어 있으면 true
     */
    public static boolean isDead(String status) {
        if (status == null) return false;
        String lower = status.toLowerCase(Locale.ROOT);
        return status.contains("사망") || status.contains("死亡") || lower.contains("dead") || lower.contains("deceased");
    }
}
