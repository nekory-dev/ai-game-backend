package dev.abandoned.aigame.game;

import java.io.InputStream;
import java.net.URL;

/**
 * 언어별 게임 데이터 파일 로더. 코드는 항상 game/파일 경로로 읽고, 이 로더가 게임 언어의 폴더(game/{언어}/파일)를 먼저 찾고
 * 없으면 한국어 폴더(game/ko/파일)를 읽는다 (파일 단위 덮어쓰기). 한국어 묶음은 game/ko/ 만 읽는다. game/ 밖의 경로는 그대로 위임한다.
 */
final class LanguageResources extends ClassLoader {
    private static final String ROOT = "game/";
    private static final String DEFAULT = "ko";

    private final ClassLoader base;
    private final String lang;

    LanguageResources(ClassLoader base, String lang) {
        super(base);
        this.base = base;
        this.lang = lang;
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        if (name.startsWith(ROOT)) {
            String rest = name.substring(ROOT.length());
            InputStream localized = base.getResourceAsStream(ROOT + lang + "/" + rest);
            if (localized == null && !DEFAULT.equals(lang)) localized = base.getResourceAsStream(ROOT + DEFAULT + "/" + rest);
            if (localized != null) return localized;
        }
        return base.getResourceAsStream(name);
    }

    @Override
    public URL getResource(String name) {
        if (name.startsWith(ROOT)) {
            String rest = name.substring(ROOT.length());
            URL localized = base.getResource(ROOT + lang + "/" + rest);
            if (localized == null && !DEFAULT.equals(lang)) localized = base.getResource(ROOT + DEFAULT + "/" + rest);
            if (localized != null) return localized;
        }
        return base.getResource(name);
    }
}
