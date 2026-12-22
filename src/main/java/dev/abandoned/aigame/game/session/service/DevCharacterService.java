package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.logic.EasterEggLoreService;
import dev.abandoned.aigame.game.session.logic.GameState;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 개발자 모드 인물 설정 뷰: 세션의 코어 DB 인물마다 공개 설정과 AI 전용 비밀 설정을 함께 돌려준다.
 * 마스킹 전의 실제 값이라 개발자 계정에만 열어야 하며, 호출부(컨트롤러)가 개발자 여부를 검사한다.
 */
@Service
public class DevCharacterService {
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    /** 화면에 풀어 보여줄 공개 설정 칸 (프롬프트에 들어가는 순서) */
    private static final String[] PUBLIC_FIELDS = {"name", "id", "title", "age", "gender", "tier", "origin", "job", "relation", "callSign", "appearance", "gear", "personality", "background"};

    private final GameSessionService sessions;
    private final EasterEggLoreService lore;
    private final GameData data;

    public DevCharacterService(GameSessionService sessions, EasterEggLoreService lore, GameData data) {
        this.sessions = sessions;
        this.lore = lore;
        this.data = data;
    }

    /**
     * [1] 세션 인물 설정 조회 (공개 설정, 비밀 설정, 프롬프트 포함 여부)
     *
     * @param userId 세션 소유자
     * @param sessionId 대상 세션
     * @return characters 배열. 비밀 설정이 없는 인물은 secretNote 가 null
     */
    public ObjectNode view(long userId, String sessionId) {
        GameSession session = sessions.load(userId, sessionId);
        GameState state = GameState.parse(session.getState());
        EasterEggLoreService.Mode mode = state.rowanEasterEggActive() ? EasterEggLoreService.Mode.ROWAN
                : state.easterEggActive() ? EasterEggLoreService.Mode.NOA : EasterEggLoreService.Mode.DEFAULT;
        ArrayNode derived = lore.apply(state.coreData(), mode, state.status().path("relationships"), state.profile(), state.seenMilestones(), state.language());
        GameData gameData = data.forLanguage(state.language());

        ObjectNode out = F.objectNode();
        ArrayNode list = out.putArray("characters");
        for (JsonNode e : derived) {
            if (!(e instanceof ObjectNode c)) continue;
            String id = c.path("id").asString("");
            ObjectNode n = list.addObject();
            for (String f : PUBLIC_FIELDS) n.put(f, c.path(f).asString(""));
            JsonNode look = gameData.lookOf(id);
            if (look != null && look.isObject()) n.set("look", look.deepCopy());
            String ageNote = gameData.ageNoteOf(id);
            if (ageNote != null) n.put("ageNote", ageNote);
            String secret = gameData.secretNoteOf(id);
            if (secret == null || secret.isBlank()) n.putNull("secretNote");
            else n.put("secretNote", secret);
            n.put("secretInPrompt", secret != null && !secret.isBlank());   // 코어 DB 인물은 매 턴 프롬프트에 들어간다
        }
        return out;
    }
}
