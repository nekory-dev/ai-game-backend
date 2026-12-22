package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.budget.BudgetGuard;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.userkey.KeyRoute;
import dev.abandoned.aigame.userkey.UserKeyService;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.logic.CoreDataFactory;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.logic.InitialStateFactory;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.gemini.service.GeminiService;
import dev.abandoned.aigame.vectors.service.VectorService;
import dev.abandoned.aigame.view.GateRules;
import java.security.SecureRandom;
import dev.abandoned.aigame.game.StoryTexts;
import dev.abandoned.aigame.game.session.support.SessionGuard;
import dev.abandoned.aigame.profile.service.ProfileService;
import dev.abandoned.aigame.ui.UiTextService;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 게임 시작과 게임 뷰(가림 처리 완료) 제공. 브라우저가 보낸 값은 전부 신뢰하지 않고 검증한다. */
@Service
public class GameSessionService {
    private static final Logger log = LoggerFactory.getLogger(GameSessionService.class);
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GameData data;
    private final GeminiService gemini;
    private final GameSessionRepository sessions;
    private final GameMessageRepository messages;
    private final ClientViewService views;
    private final VectorService vectors;
    private final TransactionTemplate tx;
    private final ProgressService progress;
    private final BudgetGuard budget;
    private final UserKeyService userKeys;
    private final SessionGuard guard;
    private final ProfileService profileService;
    private final UiTextService uiTexts;
    private final StoryTexts story;

    public GameSessionService(GameData data, GeminiService gemini, GameSessionRepository sessions, GameMessageRepository messages,
                              ClientViewService views, VectorService vectors, TransactionTemplate tx, ProgressService progress, BudgetGuard budget,
                              UserKeyService userKeys, SessionGuard guard, ProfileService profileService, UiTextService uiTexts, StoryTexts story) {
        this.progress = progress;
        this.budget = budget;
        this.userKeys = userKeys;
        this.guard = guard;
        this.profileService = profileService;
        this.uiTexts = uiTexts;
        this.story = story;
        this.data = data;
        this.gemini = gemini;
        this.sessions = sessions;
        this.messages = messages;
        this.views = views;
        this.vectors = vectors;
        this.tx = tx;
    }

    /**
     * [1] 새 게임 생성 (프로필 검증, 코어 데이터, 초기 상태, 캐시 초기화, 세션 저장)
     *
     * TS useGame.ts handleStartGame 이식. 모델 호출이 느리므로 의도적으로 트랜잭션을 걸지 않고, 저장 구간만 묶는다.
     * 모델 호출 실패는 로그만 남기고 게임 생성은 계속한다.
     *
     * @param rawProfile 브라우저가 보낸 프로필 (미신뢰)
     * @param rawRelationships 커스텀 캐릭터의 시작 호감도 (선택)
     * @return 환영 메시지만 담은 전체 뷰
     * @throws ApiException 프로필 검증 실패 시 400, 해금 전 Noa 선택 시 403
     */
    public ObjectNode create(long userId, JsonNode rawProfile, JsonNode rawRelationships) {
        ObjectNode profile = cleanProfile(rawProfile);
        KeyRoute route = budget.check(userId);   // 게임 생성도 모델을 호출(캐릭터 시트, 캐시 초기화)하므로 한도에 막힌 사용자는 거절
        return userKeys.runAs(userId, route, () -> createWith(userId, profile, rawRelationships));
    }

    /** [1-1] 새 게임 생성 본처리 (이용자 키 문맥 안에서 실행) */
    private ObjectNode createWith(long userId, ObjectNode profile, JsonNode rawRelationships) {
        String chosen = profile.path("name").asString("");
        // 선택 화면은 Noa 해금 후에만 노출하므로 서버도 호감도 1000 미만이면 거부
        if (CharacterNames.is(chosen, "noa") && progress.progress(userId).path("highestNoaAffinity").asDouble(0) < 1000) {
            throw ApiException.of(HttpStatus.FORBIDDEN, "error.character_locked");
        }
        String lang = uiTexts.resolve(profileService.language(userId));   // 계정 언어로 고정 (없으면 기본 언어)
        // 프리셋은 한국어 원본과 게임 언어의 프리셋 중 하나와 이름, 배경이 같으면 프리셋 (영어 화면은 영어 배경을 보내므로)
        GameData gameData = data.forLanguage(lang);
        if (!GameState.DEFAULT_LANGUAGE.equals(lang)) {   // 프리셋 이름은 게임 언어의 표준 이름으로 (식별자가 게임 언어와 같아야 한다)
            String presetId = CharacterNames.idOf(chosen);
            if (presetId != null) profile.put("name", CharacterNames.nameOf(presetId, lang));
        }
        profile.put("gender", dev.abandoned.aigame.game.session.logic.GenderText.localize(profile.path("gender").asString(""), lang));   // 선택값(한국어)을 게임 언어 표기로
        boolean preset = InitialStateFactory.isPresetProfile(data, profile) || InitialStateFactory.isPresetProfile(gameData, profile);

        ArrayNode coreData = CoreDataFactory.generate(data.forLanguage(lang), profile, CoreDataFactory.CallSigns.of(uiTexts.publicBundle(lang).strings()), shownNameOf(profile, lang));   // 게임 언어의 인물 설정으로 시작
        ArrayNode relationships;
        boolean customRelationships = !preset && rawRelationships != null && rawRelationships.isArray();
        relationships = customRelationships ? cleanRelationships(gameData, profile, rawRelationships) : InitialStateFactory.relationships(gameData, profile);

        if (!preset) {
            try {
                ObjectNode entry = gemini.analyzeCustomCharacter(profile, profile, coreData, lang);
                coreData.insert(0, entry);
                String relation = entry.path("relation").asString("");
                if (!relation.isEmpty() && !customRelationships) relationships = InitialStateFactory.relationsFromText(gameData, relation, relationships, lang);
            } catch (RuntimeException e) {
                log.error("Could not generate the character sheet of a custom character: {}", e.getMessage());
            }
        }

        InitialStateFactory.NewGame start = InitialStateFactory.newGame(gameData, profile, coreData, relationships, InitialStateFactory.StatusTexts.of(key -> story.get(lang, key)));
        GameState state = GameState.create(profile, coreData, start.status());
        state.putEnglishName(profile.path("name").asString(""), profile.path("englishName").asString(""));
        state.language(lang);

        try {
            ObjectNode init = gemini.initializeChat(profile, BooleanNode.FALSE, BooleanNode.FALSE, List.of(), lang);
            state.cacheNames().set("narrative", init.path("cacheName").path("narrative"));
            state.cacheNames().set("status", init.path("cacheName").path("status"));
            state.cacheHashes().set("narrative", init.path("cacheHash").path("narrative"));
            state.cacheHashes().set("status", init.path("cacheHash").path("status"));
        } catch (RuntimeException e) {
            log.error("Could not initialise the story context caches: {}", e.getMessage());
        }

        GameSession session = new GameSession(UUID.randomUUID().toString(), userId, newSalt(), GameState.SCHEMA_VERSION, state.toJson());
        String shownName = shownNameOf(profile, lang);
        String ready = uiTexts.publicBundle(lang).strings().getOrDefault("chat.welcome_ready", InitialStateFactory.READY_KO);
        GameMessage welcome = new GameMessage(session.getId(), 0, "model", InitialStateFactory.welcomeText(profile, start.status(), start.playerJob(), shownName, ready))
                .status(ClientViewService.snapshot(start.status()).toString()).gate(ClientViewService.gate(session, state).snapshot());
        // 정리 대상 진행 게임이 응답 생성 중이면 409
        guard.runExclusive(sessions.findWorking(userId).stream().map(GameSession::getId).toList(), () -> {
            tx.executeWithoutResult(s -> {
                deleteOtherWorking(userId, session.getId());      // 진행 중 게임은 하나만 유지 (나머지는 슬롯에 보관)
                sessions.save(session);
                messages.save(welcome);
            });
            return null;
        });
        return views.view(session, state, List.of(welcome));
    }

    /**
     * [1-2] 첫 메시지에 보일 플레이어 이름 (한국어 게임은 입력한 이름, 다른 언어는 영문 이름이 있으면 그것)
     *
     * 영문 이름은 직접 입력한 값, 없으면 프리셋 인물의 영문 이름이다. 둘 다 없으면 입력한 이름.
     */
    private String shownNameOf(JsonNode profile, String lang) {
        String name = profile.path("name").asString("");
        if (!CharacterNames.showsEnglishName(lang)) return name;
        String own = profile.path("englishName").asString("");
        if (!own.isEmpty()) return own;
        String id = CharacterNames.idOf(name);
        String preset = id == null ? null : data.englishNameOf(id);
        return preset != null ? preset : name;
    }

    /**
     * [2] 마지막으로 진행한 게임 뷰 조회
     *
     * @throws ApiException 진행 중인 게임이 없으면 404
     */
    public ObjectNode current(long userId) {
        List<GameSession> working = sessions.findWorking(userId);
        if (working.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "No game.");
        GameSession session = working.get(0);
        return views.view(session, GameState.parse(session.getState()));
    }

    /**
     * [3] 지정 세션 뷰 조회 (본인 세션만)
     */
    public ObjectNode view(long userId, String sessionId) {
        GameSession session = load(userId, sessionId);
        return views.view(session, GameState.parse(session.getState()));
    }

    /**
     * [4] 텍스트 내보내기용 스토리 조회 (메시지별로 해당 턴 종료 시점 기준으로 가림)
     */
    public ObjectNode export(long userId, String sessionId) {
        GameSession session = load(userId, sessionId);
        return views.export(session, GameState.parse(session.getState()));
    }

    /**
     * [5] 게임 삭제 (메시지는 cascade, 장기 기억 벡터도 함께 삭제)
     */
    public void deleteSession(long userId, GameSession session) {
        vectors.clear(userId, session.getId());
        sessions.delete(session);
    }

    /**
     * [6] 해당 사용자의 진행 중 게임 삭제 (keepId 제외, 저장 슬롯은 건드리지 않음)
     *
     * @param keepId 남길 세션 ID
     */
    public void deleteOtherWorking(long userId, String keepId) {
        for (GameSession other : sessions.findWorking(userId)) if (!other.getId().equals(keepId)) deleteSession(userId, other);
        sessions.flush();
    }

    /**
     * [7] 진행 중인 게임 종료
     *
     * @throws ApiException 저장 슬롯 세션이면 409 (슬롯 삭제 API 사용)
     */
    public void delete(long userId, String sessionId) {
        GameSession session = load(userId, sessionId);
        if (session.getSlot() != null) throw ApiException.of(HttpStatus.CONFLICT, "error.slot_use_delete");
        // 응답 생성 중이면 409
        guard.runExclusive(List.of(sessionId), () -> {
            tx.executeWithoutResult(s -> deleteSession(userId, session));
            return null;
        });
    }

    /**
     * [8] 본인 세션 조회
     *
     * @throws ApiException 없거나 타인 세션이면 404 (존재 여부를 숨김)
     */
    public GameSession load(long userId, String sessionId) {
        return sessions.findByIdAndUserId(sessionId, userId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Game not found."));
    }

    // ------------------------------------------------------------------ input checks

    /**
     * [9] 프로필 입력 검증 및 정제 (허용 필드만 복사)
     *
     * @param raw 브라우저가 보낸 프로필 JSON
     * @throws ApiException 필수값 누락, 타입 오류, 길이 초과, initialTier 범위(0~1000) 위반 시 400
     */
    /** 영문 이름: 영문자로 시작하는 한 단어 또는 공백, 어포스트로피, 하이픈으로 이은 영문 (예: Alex, Mary Ann) */
    private static final java.util.regex.Pattern ENGLISH_NAME = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z '-]{0,31}");

    static ObjectNode cleanProfile(JsonNode raw) {
        if (raw == null || !raw.isObject()) throw new ApiException(HttpStatus.BAD_REQUEST, "profile: Required");
        ObjectNode p = F.objectNode();
        p.put("name", text(raw, "name", 1, 40).strip());
        if (p.get("name").stringValue().isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "profile.name: Required");
        String english = text(raw, "englishName", 0, 32).strip();
        if (!english.isEmpty()) {
            if (!ENGLISH_NAME.matcher(english).matches()) throw new ApiException(HttpStatus.BAD_REQUEST, "profile.englishName: Expected English letters");
            p.put("englishName", english);
        }
        p.put("age", text(raw, "age", 0, 12));
        p.put("gender", text(raw, "gender", 0, 20));
        p.put("tier", text(raw, "tier", 0, 60));
        p.put("cyberware", text(raw, "cyberware", 0, 600));
        p.put("background", text(raw, "background", 0, 2500));
        JsonNode tier = raw.get("initialTier");
        if (tier != null && !tier.isNull()) {
            if (!tier.isIntegralNumber() || tier.asInt() < 0 || tier.asInt() > 1000) throw new ApiException(HttpStatus.BAD_REQUEST, "profile.initialTier: Expected an integer between 0 and 1000");
            p.put("initialTier", tier.asInt());
        }
        return p;
    }

    /**
     * [10] 프로필 문자열 필드 검증 (null 은 빈 문자열, 길이 min~max)
     *
     * @throws ApiException 문자열이 아니거나 길이 범위를 벗어나면 400
     */
    private static String text(JsonNode raw, String field, int min, int max) {
        JsonNode n = raw.get(field);
        String v = n == null || n.isNull() ? "" : n.isString() ? n.stringValue() : null;
        if (v == null) throw new ApiException(HttpStatus.BAD_REQUEST, "profile." + field + ": Expected a string");
        if (v.length() < min || v.length() > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "profile." + field + ": Expected " + min + "-" + max + " characters");
        }
        return v;
    }

    /**
     * [11] 커스텀 캐릭터의 시작 호감도 정제
     *
     * 알려진 코어 캐릭터만 대상으로 하고 본인은 제외한다. 누락값은 10, 범위는 -1000 ~ GateRules.maxStartingAffinity 로 제한.
     */
    private ArrayNode cleanRelationships(GameData gameData, JsonNode profile, JsonNode raw) {
        String player = profile.path("name").asString("").strip();
        java.util.Map<String, Double> given = new java.util.HashMap<>();
        for (JsonNode r : raw) {
            JsonNode id = r.get("targetId");
            JsonNode affinity = r.get("affinity");
            if (id != null && id.isString() && affinity != null && affinity.isNumber()) given.put(id.stringValue(), affinity.asDouble());
        }
        ArrayNode result = F.arrayNode();
        for (ObjectNode core : gameData.coreLoreData()) {
            String id = core.path("id").asString("");
            String name = core.path("name").asString("").split(" ")[0];
            if (name.equals(player)) continue;
            double a = given.getOrDefault(id, 10.0);
            a = Math.max(-1000, Math.min(Math.min(1000, GateRules.maxStartingAffinity(id)), a));
            ObjectNode rel = F.objectNode();
            rel.put("targetId", id);
            rel.put("targetName", name);
            rel.put("affinity", (int) Math.round(a));
            result.add(rel);
        }
        return result;
    }

    /**
     * [12] 세션 salt 생성 (SecureRandom 8바이트, 16진수 문자열)
     */
    private static String newSalt() {
        byte[] b = new byte[8];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
