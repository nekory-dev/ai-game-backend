package dev.abandoned.aigame.support;

import dev.abandoned.aigame.game.ClasspathGameData;
import java.net.URL;
import java.net.URLClassLoader;

/**
 * 원본 비교 테스트용 게임 데이터: 고정본 캐릭터와 프리셋(src/test/resources/fixtures/original-characters)을 읽음.
 * 원본 프로그램 녹화본(프롬프트, 브라우저 코드와의 동등성)이 이 캐릭터로 만들어졌으므로, 비교 테스트는 이 고정본만 사용할 것.
 * 스토리 설정을 수정해도 로직 테스트가 깨지지 않게 하는 용도. 실제 설정이 지킬 조건은 StorySettingsGuardTest 담당.
 */
public final class OriginalData {
    private OriginalData() {}

    /**
     * [1] 고정본 캐릭터 폴더만 읽는 ClasspathGameData 생성
     *
     * @throws IllegalStateException 고정본 폴더가 없을 때 발생
     */
    public static ClasspathGameData create() {
        URL root = OriginalData.class.getResource("/fixtures/original-characters/");
        if (root == null) throw new IllegalStateException("fixtures/original-characters is missing");
        // 부모 로더 없음: 고정본 파일만 찾고 애플리케이션의 실제 game/characters 는 읽지 않음
        return new ClasspathGameData(new URLClassLoader(new URL[] {root}, null)) {
            // 원본 녹화본(gemini.json.gz)이 만들어진 때의 모델: 실제 서비스 모델을 바꿔도 녹화본 비교가 깨지지 않게 고정
            @Override public String narrativeModel() { return "gemini-3.5-flash"; }
            @Override public String statusModel() { return "gemini-2.5-flash"; }
        };
    }
}
