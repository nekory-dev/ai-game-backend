package dev.abandoned.aigame.game;

import dev.abandoned.aigame.ui.UiTextService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 서버가 이야기 진행 중에 직접 쓰는 문구(마일스톤 알림, 기본값, 호칭)의 창구. 문구는 i18n 문구 파일(story.*, status.*)에 있고,
 * 이 문구는 클라이언트 응답에 실리지 않는다 (스포일러 문구는 조건부 영역에 있어 공개 번들에 들어가지 않는다).
 * 게임 언어 범위({@link PromptLanguage}) 안에서는 그 언어의 문구를, 밖에서는 한국어 문구를 돌려준다.
 */
@Component
public class StoryTexts {
    /** 문구 파일을 읽어 두는 공용 한국어용 인스턴스 (서비스를 직접 만드는 테스트용) */
    private static volatile UiTextService sharedUi;

    private final UiTextService texts;
    private final GameData data;

    @Autowired
    public StoryTexts(UiTextService texts, GameData data) {
        this.texts = texts;
        this.data = data;
    }

    /** [0] 스프링 없이 서비스를 만드는 테스트용 (기본 문구 파일을 한 번만 읽어 공유) */
    public static StoryTexts standalone(GameData data) {
        UiTextService ui = sharedUi;
        if (ui == null) {
            synchronized (StoryTexts.class) {
                if (sharedUi == null) sharedUi = new UiTextService();
                ui = sharedUi;
            }
        }
        return new StoryTexts(ui, data);
    }

    /**
     * [1] 지금 게임 언어의 문구 (언어 범위 밖이면 한국어)
     *
     * @throws IllegalStateException 키가 없을 때 (코드와 문구 파일이 어긋남)
     */
    public String get(String key) {
        return get(PromptLanguage.current(), key);
    }

    /** [2] 지정한 언어의 문구 */
    public String get(String lang, String key) {
        String value = texts.text(lang, key);
        if (value == null) throw new IllegalStateException("Missing story text " + key);
        return value;
    }

    /**
     * [3] 문구에 보일 플레이어 이름 (한국어는 입력한 이름, 다른 언어는 직접 입력한 영문 이름, 없으면 프리셋의 영문 이름, 없으면 입력한 이름)
     */
    public String shownName(String name, JsonNode profile) {
        if (!CharacterNames.showsEnglishName(PromptLanguage.current())) return name;
        String own = profile.path("englishName").asString("");
        if (!own.isEmpty()) return own;
        String id = CharacterNames.idOf(name);
        String preset = id == null ? null : data.englishNameOf(id);
        return preset != null ? preset : name;
    }
}
