package dev.abandoned.aigame.game.session.support;

import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.ui.UiTextService;
import org.springframework.stereotype.Service;

/**
 * 응답 생성 중 거절 문구 선택. 진행 모드에 따라 RW.X. Rowan, NO.X. Noa, 그 외 C.P. 문구를 고른다.
 */
@Service
public class BusyTextService {

    static final String CP_KEY = "system.busy_cp";
    static final String ROWAN_KEY = "secret.rowan.busy";
    static final String NOA_KEY = "secret.noa.busy";

    private final GameSessionRepository sessions;
    private final UiTextService texts;

    public BusyTextService(GameSessionRepository sessions, UiTextService texts) {
        this.sessions = sessions;
        this.texts = texts;
    }

    /**
     * [1] 세션 모드별 거절 문구 조회
     *
     * RW.X. 활성이 NO.X. 활성보다 우선 (SlotService 미리보기와 같은 순서). 세션을 못 읽으면 C.P. 문구. 조회 실패는 거절 응답에 영향 금지.
     *
     * @param sessionId 거절 대상 세션 ID
     * @return 화면에 그대로 표시할 문구
     */
    public String forSession(String sessionId) {
        String lang = texts.resolve(null);
        try {
            var session = sessions.findById(sessionId);
            if (session.isPresent()) {
                GameState state = GameState.parse(session.get().getState());
                lang = texts.resolve(state.language());   // 게임에 고정된 언어
                if (state.rowanEasterEggActive()) return gatedText(lang, ROWAN_KEY);
                if (state.easterEggActive()) return gatedText(lang, NOA_KEY);
            }
        } catch (RuntimeException e) {
            // 모드를 못 읽으면 C.P. 문구
        }
        return texts.publicBundle(lang).strings().get(CP_KEY);
    }

    private String gatedText(String lang, String key) {
        String text = texts.gated(lang, key).get(key);
        return text != null ? text : texts.publicBundle(lang).strings().get(CP_KEY);
    }
}
