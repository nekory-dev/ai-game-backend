package dev.abandoned.aigame.common;

import dev.abandoned.aigame.ui.UiTextService;
import java.util.Map;

/**
 * 오류 문구 창구. 문구는 i18n 문구 파일의 error.* 키에 있고, 자리표시자 {이름} 은 값으로 채운다.
 * 예외를 던지는 쪽은 한국어 문구를 알 수 없으므로(키만 알고 있음) 기본 문구 파일을 한 번 읽어 공유한다.
 */
public final class ErrorTexts {
    private static volatile UiTextService shared;

    private ErrorTexts() {
    }

    private static UiTextService ui() {
        UiTextService ui = shared;
        if (ui == null) {
            synchronized (ErrorTexts.class) {
                if (shared == null) shared = new UiTextService();
                ui = shared;
            }
        }
        return ui;
    }

    /**
     * [1] 오류 문구 조회
     *
     * @param lang 언어 코드 (지원하지 않으면 기본 언어, 없는 키는 기본 언어 문구로 대체)
     * @param key error.* 키
     * @param args 자리표시자 값 (없으면 null)
     * @throws IllegalStateException 키가 없을 때 (코드와 문구 파일이 어긋남)
     */
    public static String text(String lang, String key, Map<String, String> args) {
        String value = ui().text(lang, key);
        if (value == null) throw new IllegalStateException("Missing error text " + key);
        if (args != null) for (Map.Entry<String, String> e : args.entrySet()) value = value.replace("{" + e.getKey() + "}", e.getValue());
        return value;
    }

    /** [2] 기본 언어(한국어) 오류 문구 */
    public static String ko(String key, Map<String, String> args) {
        return text("ko", key, args);
    }
}
