package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.budget.BudgetGuard;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.userkey.CallerKey;
import dev.abandoned.aigame.userkey.KeyRoute;
import dev.abandoned.aigame.userkey.UserKeyService;
import dev.abandoned.aigame.budget.UsageRecorder;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.common.ErrorTexts;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.StoryTexts;
import dev.abandoned.aigame.game.session.entity.GameAutosave;
import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.entity.UserUnlock;
import dev.abandoned.aigame.game.session.logic.EasterEggLoreService;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.logic.MilestonePopups;
import dev.abandoned.aigame.game.session.logic.NpcMemoryNotes;
import dev.abandoned.aigame.game.session.logic.NpcMemoryReconciler;
import dev.abandoned.aigame.game.session.logic.TurnLogic;
import dev.abandoned.aigame.game.session.repository.GameAutosaveRepository;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.game.session.repository.TurnPromptStore;
import dev.abandoned.aigame.game.session.repository.UserUnlockRepository;
import dev.abandoned.aigame.game.session.support.BackgroundWork;
import dev.abandoned.aigame.game.session.support.SessionGuard;
import dev.abandoned.aigame.gemini.exception.GeminiFailure;
import dev.abandoned.aigame.gemini.service.GeminiService;
import dev.abandoned.aigame.gemini.support.PromptCapture;
import dev.abandoned.aigame.vectors.dto.SaveVectorRequest;
import dev.abandoned.aigame.vectors.dto.ScoredMemory;
import dev.abandoned.aigame.vectors.service.VectorService;
import dev.abandoned.aigame.view.GateRules;
import dev.abandoned.aigame.view.GateState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 서버에서 진행하는 게임 1턴 처리. TS useAIEngine.ts 이식: 저장 상태로 서사 요청 구성, 모델 2패스(서사, 상태) 실행,
 * 결과를 상태에 병합, 장기 기억 저장. 클라이언트는 플레이어 입력만 전달.
 */
@Service
public class TurnService {
    private static final Logger log = LoggerFactory.getLogger(TurnService.class);
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final int LOG_COMPRESSION_BATCH = 20;
    private static final int MAX_MESSAGE = 6000;
    private static final String FURY_NOTE = "\n\n[ SYSTEM_NOTE: The player previously attempted to mention 'Noa', triggering Rowan's censorship protocol. "
            + "Rowan is now extremely furious and hysterical about this. She threatens to kill the player if they defy her again. ]";

    private final GameData data;
    private final GeminiService gemini;
    private final GameSessionService sessionService;
    private final GameMessageRepository messages;
    private final GameSessionRepository sessions;
    private final UserUnlockRepository unlocks;
    private final EasterEggLoreService lore;
    private final MilestonePopups popups;
    private final ClientViewService views;
    private final VectorService vectors;
    private final BackgroundWork background;
    private final MemoryCompressor compressor;
    private final GameAutosaveRepository autosaves;
    private final AppProperties.Rag rag;
    private final TransactionTemplate tx;
    private final TurnPromptStore promptStore;

    private final SessionGuard guard;
    private final BudgetGuard budget;
    private final UsageRecorder usageRecorder;
    private final UserKeyService userKeys;
    private final ProgressService progress;
    private final QuillService quill;

    private final StoryTexts story;

    public TurnService(GameData data, GeminiService gemini, GameSessionService sessionService, GameMessageRepository messages,
                       GameSessionRepository sessions, UserUnlockRepository unlocks, EasterEggLoreService lore, MilestonePopups popups,
                       ClientViewService views, VectorService vectors, BackgroundWork background, MemoryCompressor compressor,
                       GameAutosaveRepository autosaves, SessionGuard guard, BudgetGuard budget, UsageRecorder usageRecorder, AppProperties props,
                       TransactionTemplate tx, TurnPromptStore promptStore, UserKeyService userKeys, ProgressService progress, QuillService quill, StoryTexts story) {
        this.data = data;
        this.gemini = gemini;
        this.sessionService = sessionService;
        this.messages = messages;
        this.sessions = sessions;
        this.unlocks = unlocks;
        this.lore = lore;
        this.popups = popups;
        this.views = views;
        this.vectors = vectors;
        this.background = background;
        this.compressor = compressor;
        this.autosaves = autosaves;
        this.guard = guard;
        this.budget = budget;
        this.usageRecorder = usageRecorder;
        this.rag = props.getRag();
        this.tx = tx;
        this.promptStore = promptStore;
        this.userKeys = userKeys;
        this.progress = progress;
        this.quill = quill;
        this.story = story;
    }

    // 서사 패스와 상태 패스를 모두 수행하는 1턴 진행
    public ObjectNode play(long userId, String sessionId, String message) {
        return play(userId, sessionId, message, false);
    }

    /**
     * [1] 플레이어 입력 1턴 진행 (서사 패스 후 상태 패스)
     *
     * 세션 단위 단독 실행. narrativeOnly 면 서사 패스 후 중단하고 상태 패스는 대기 상태로 서버에 보관.
     *
     * @param message 플레이어 입력 (공백 불가, 최대 MAX_MESSAGE 자)
     * @param narrativeOnly true 면 서사만 먼저 응답 (이후 {@link #completeStatus} 로 상태 패스 수행)
     * @return 델타 뷰 (추가 메시지, 팝업, 이벤트, 오류 포함)
     * @throws ApiException 입력 검증 실패 시 400, 상태 동기화 대기 또는 저장 슬롯이면 409
     */
    public ObjectNode play(long userId, String sessionId, String message, boolean narrativeOnly) {
        if (message == null || message.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "message: Required");
        if (message.length() > MAX_MESSAGE) throw new ApiException(HttpStatus.BAD_REQUEST, "message: Too big: expected string to have <=" + MAX_MESSAGE + " characters");
        KeyRoute route = budget.check(userId);   // 비용 한도 초과 시 모델 호출 전에 거절, 크레딧 소진 + 이용자 키 등록이면 이용자 키 경로
        return userKeys.runAs(userId, route, () -> guarded(sessionId, () -> capturing(sessionId, () -> doPlay(userId, sessionId, message, narrativeOnly, false))));
    }

    /**
     * [2] 1턴 본처리 (차단 검사, 서사/상태 모델 호출, 상태 병합, 저장)
     *
     * 시작 시 자동 저장본 기록 (되돌리기용). 모델 호출 실패 시 오류 턴으로 저장,
     * 상태 패스 실패 또는 보류 시 pass2Failed 를 남기고 서사만 저장.
     */
    private ObjectNode doPlay(long userId, String sessionId, String message, boolean narrativeOnly, boolean choiceScene) {
        GameSession session = sessionService.load(userId, sessionId);
        GameState state = GameState.parse(session.getState());
        if (state.pass2Failed() != null) {
            throw ApiException.of(HttpStatus.CONFLICT, "error.status_sync_required");
        }
        if (session.getSlot() != null) throw ApiException.of(HttpStatus.CONFLICT, "error.slot_not_playable");
        if (!choiceScene && state.quillPending()) throw ApiException.of(HttpStatus.CONFLICT, "error.choice_required");
        if (!choiceScene) {   // 선택 뒤 장면 턴은 선택 적용 때 정한 지시를 그대로 쓴다
            quill.prepare(state);
            state.quillDirectives(quill.directives(state, session.getTurnNo()));
        }
        List<GameMessage> stored = messages.findAllOf(sessionId);
        GateState gateBefore = ClientViewService.gate(session, state);
        autosaves.save(new GameAutosave(sessionId, session.getState(), session.getTurnNo(), nextSeq(stored) - 1));   // 되돌리기용 자동 저장

        if (isBlockedByRowan(state, message)) return blockedTurn(session, state, stored, message, gateBefore);

        // Rowan 격분 안내는 1회만 서사에 전달 (턴이 저장될 때만 상태에 반영)
        String effective = state.rowanFuryTriggered() ? message + FURY_NOTE : message;
        state.rowanFuryTriggered(false);
        ArrayNode derived = derivedCoreData(state);
        ArrayNode pruned = TurnLogic.pruneCoreData(derived, state.status(), state.profile(), effective);
        ArrayNode history = TurnLogic.history(turns(stored));

        ObjectNode narrative;
        ObjectNode result;
        Recall recall;
        try {
            recall = retrieve(userId, sessionId, effective, history);
            narrative = gemini.sendMessageNarrative(narrativeBody(state, effective, history, pruned, recall.memories(),
                    NpcMemoryNotes.select(state.status(), state.playerName(), state.seenMilestones(), message)));
            usageRecorder.record(userId, sessionId, 1, data.narrativeModel(), narrative.path("usage"));   // 이후 단계가 실패해도 나간 비용은 남김
            String narrativeText = narrative.path("narrative").asString("");
            if (narrativeText.isEmpty()) throw ApiException.of(HttpStatus.BAD_GATEWAY, "error.empty_narrative");
            rememberCaches(state, narrative);
            result = narrativeOnly ? null
                    : gemini.sendMessageStatus(statusBody(state, effective, narrativeText, narrative.path("thinking").asString(""), derived, narrative.path("sources")));
            if (result != null) {
                rememberCaches(state, result);
                usageRecorder.record(userId, sessionId, 2, data.statusModel(), result.path("usage"));
            }
        } catch (RuntimeException e) {
            return failedTurn(session, state, stored, message, e);
        }

        String narrativeText = narrative.path("narrative").asString("");
        String thinking = narrative.path("thinking").asString("");
        ObjectNode usage = usageOfPass1(narrative.path("usage"), recall, state.status().path("compressedMemories").size(), pruned.size(), derived.size());
        int seq = nextSeq(stored);

        if (result == null || result.path("pass2Failed").asBoolean(false)) {
            ObjectNode failed = F.objectNode();
            failed.put("message", effective);
            failed.put("narrativeText", result != null && result.has("narrative") ? result.path("narrative").asString(narrativeText) : narrativeText);
            failed.put("thinkingText", thinking);
            failed.put("fresh", narrativeOnly);                       // 상태 패스 미시도 여부
            failed.set("sources", narrative.path("sources").isArray() ? narrative.get("sources") : F.arrayNode());
            state.pass2Failed(failed);
            GameMessage user = new GameMessage(sessionId, seq, "user", message);
            GameMessage model = new GameMessage(sessionId, seq + 1, "model", failed.path("narrativeText").asString(narrativeText))
                    .thinking(thinking).usageInfo(usage.toString()).status(ClientViewService.snapshot(state.status()).toString());
            persist(session, state, session.getTurnNo(), List.of(user, model), List.of());
            return result(session, state, gateBefore, List.of(user, model), List.of(), List.of(), null);
        }

        Applied applied = applySuccess(state, result, narrativeText, derived, session.getTurnNo());
        MilestonePopups.Result milestone = popups.derive(applied.status().path("relationships"), state.playerName(), state.seenMilestones(), state.language());
        state.addMilestones(milestone.newKeys());

        String content = result.path("text").asString(narrativeText) + (applied.tierUnlocked() ? tierAlert(state) : "");
        ObjectNode fullUsage = withPass2(usage, result.path("usage"), TurnLogic.memoryTurn(message, content));
        GameMessage user = new GameMessage(sessionId, seq, "user", message);
        GameMessage model = new GameMessage(sessionId, seq + 1, "model", content).thinking(thinking)
                .statusThinking(result.path("statusThinking").asString("")).usageInfo(fullUsage.toString())
                .status(ClientViewService.snapshot(applied.status()).toString());
        persist(session, state, session.getTurnNo() + 1, List.of(user, model), applied.unlockKeys(), themeTriggers(applied.events()));

        afterTurn(userId, sessionId, message, content, applied);
        return result(session, state, gateBefore, List.of(user, model), milestone.popups(), applied.events(), null);
    }

    /**
     * [2-1] Noa의 부탁에 대한 선택(수락, 거절) 처리 후 그 결과 장면 1턴 진행
     *
     * 선택은 장면 턴보다 먼저 저장해 장면 생성이 실패해도 유지한다. 장면 턴은 크레딧을 차감하지 않는다 (한도 거절도 없음).
     *
     * @param value "ACCEPT" 또는 "DECLINE"
     * @throws ApiException 값이 올바르지 않으면 400, 선택할 항목이 없으면 409
     */
    public ObjectNode choose(long userId, String sessionId, String value) {
        boolean accept = "ACCEPT".equals(value);
        if (!accept && !"DECLINE".equals(value)) throw new ApiException(HttpStatus.BAD_REQUEST, "value: Invalid");
        KeyRoute route = budget.peek(userId);   // 무료 턴: 한도로 거절하지 않고 키 경로만 판정
        return userKeys.runAs(userId, route, () -> guarded(sessionId, () -> capturing(sessionId, () -> doChoose(userId, sessionId, accept))));
    }

    private ObjectNode doChoose(long userId, String sessionId, boolean accept) {
        GameSession session = sessionService.load(userId, sessionId);
        GameState state = GameState.parse(session.getState());
        if (!quill.enabled() || !state.quillPending()) throw ApiException.of(HttpStatus.CONFLICT, "error.no_choice");
        if (state.pass2Failed() != null) throw ApiException.of(HttpStatus.CONFLICT, "error.status_sync_required");
        quill.applyChoice(state, accept);
        persistSessionOnly(session, state);   // 결정 확정 (이후 장면 턴이 실패해도 유지)
        return UsageRecorder.withoutCharge(() -> doPlay(userId, sessionId, story.get(state.language(), accept ? "story.choice_accept_message" : "story.choice_decline_message"), false, true));
    }

    /**
     * [3] 상태 패스 실패 턴의 상태 패스 재시도
     */
    public ObjectNode retryStatus(long userId, String sessionId) {
        KeyRoute route = budget.check(userId);   // 재시도도 비용이 드는 호출이므로 한도 적용 (completeStatus 는 같은 턴의 연속이라 제외)
        return userKeys.runAs(userId, route, () -> guarded(sessionId, () -> capturing(sessionId, () -> doStatus(userId, sessionId))));
    }

    /**
     * [4] 서사 패스 후 중단된 턴의 상태 패스 수행 (실패 후 대기 상태와 동일한 처리)
     */
    public ObjectNode completeStatus(long userId, String sessionId) {
        KeyRoute route = budget.peek(userId);   // 이미 시작된 턴의 연속이므로 거절하지 않고 키 경로만 판정
        return userKeys.runAs(userId, route, () -> guarded(sessionId, () -> capturing(sessionId, () -> doStatus(userId, sessionId))));
    }

    /**
     * [5] 대기 중인 상태 패스 실행 및 결과 병합
     *
     * 실패 시 pass2Failed 유지하고 재시도 또는 건너뛰기 허용 (유실 없음). 성공 시 마지막 모델 메시지에 상태를 채워 턴 종결.
     * 대기 중인 상태 패스가 없으면(다른 기기가 먼저 끝냈거나 응답이 유실된 뒤의 재요청) 오류 대신 현재 상태와 마지막 모델 메시지를 돌려준다 (멱등, 모델 호출 없음).
     */
    private ObjectNode doStatus(long userId, String sessionId) {
        GameSession session = sessionService.load(userId, sessionId);
        GameState state = GameState.parse(session.getState());
        ObjectNode failed = state.pass2Failed();
        List<GameMessage> stored = messages.findAllOf(sessionId);
        GateState gateBefore = ClientViewService.gate(session, state);
        if (failed == null) {
            GameMessage lastMessage = stored.isEmpty() ? null : stored.get(stored.size() - 1);
            List<GameMessage> tail = lastMessage != null && "model".equals(lastMessage.getRole()) ? List.of(lastMessage) : List.of();
            log.info("상태 패스 재요청: 대기 중인 상태 패스가 없어 현재 상태를 반환 (session={})", sessionId);
            return result(session, state, gateBefore, tail, List.of(), List.of(), null);
        }
        ArrayNode derived = derivedCoreData(state);

        String narrativeText = failed.path("narrativeText").asString("");
        ObjectNode result;
        boolean fresh = failed.path("fresh").asBoolean(false);
        try {
            ObjectNode body = statusBody(state, failed.path("message").asString(""), narrativeText, failed.path("thinkingText").asString(""), derived,
                    fresh ? failed.path("sources") : F.arrayNode());
            result = fresh ? gemini.sendMessageStatus(body) : gemini.retryStatus(body);
            if (result != null) {
                rememberCaches(state, result);
                usageRecorder.record(userId, sessionId, 2, data.statusModel(), result.path("usage"));
            }
        } catch (RuntimeException e) {
            // 플레이어가 재시도 또는 건너뛰기 가능 (유실 없음). 서사 본문이 섞이지 않도록 예외 종류와 짧은 메시지만 기록
            String detail = String.valueOf(e.getMessage());
            log.warn("상태 패스 실패: {} {}", e.getClass().getSimpleName(), detail.length() > 200 ? detail.substring(0, 200) : detail);
            ObjectNode error = turnError(e, state.language());
            failed.put("fresh", false);
            persistSessionOnly(session, state);
            return result(session, state, gateBefore, List.of(), List.of(), List.of(), error);
        }
        if (result == null || result.path("pass2Failed").asBoolean(false)) {
            failed.put("fresh", false);
            persistSessionOnly(session, state);
            return result(session, state, gateBefore, List.of(), List.of(), List.of(), null);
        }

        state.pass2Failed(null);
        Applied applied = applySuccess(state, result, narrativeText, derived, session.getTurnNo());
        MilestonePopups.Result milestone = popups.derive(applied.status().path("relationships"), state.playerName(), state.seenMilestones(), state.language());
        state.addMilestones(milestone.newKeys());

        // 실패 턴의 서사 메시지가 마지막 메시지: 여기서 상태 채움
        GameMessage last = stored.get(stored.size() - 1);
        String content = result.path("text").asString(last.getContent()) + (applied.tierUnlocked() ? tierAlert(state) : "");
        ObjectNode usage = last.getUsageInfo() == null ? null : (ObjectNode) json(last.getUsageInfo());
        last.content(content).statusThinking(result.path("statusThinking").asString(""))
                .status(ClientViewService.snapshot(applied.status()).toString());
        if (usage != null) last.usageInfo(withPass2(usage, result.path("usage"), TurnLogic.memoryTurn(failed.path("message").asString(""), content)).toString());
        // 턴 종결: 사용자 메시지에도 서사와 같은 턴 종료 시점 gate 기록
        List<GameMessage> turn = stored.size() >= 2 && stored.get(stored.size() - 2).getRole().equals("user")
                ? List.of(stored.get(stored.size() - 2), last) : List.of(last);
        persist(session, state, session.getTurnNo() + 1, turn, applied.unlockKeys(), themeTriggers(applied.events()));

        afterTurn(userId, sessionId, failed.path("message").asString(""), content, applied);
        return result(session, state, gateBefore, List.of(last), milestone.popups(), applied.events(), null);
    }

    /**
     * [6] 실패한 턴의 상태 패스 포기 및 스토리 계속 진행
     */
    public ObjectNode skipStatus(long userId, String sessionId) {
        return guarded(sessionId, () -> {
            GameSession session = sessionService.load(userId, sessionId);
            GameState state = GameState.parse(session.getState());
            GateState gateBefore = ClientViewService.gate(session, state);
            if (state.pass2Failed() != null) {
                state.pass2Failed(null);
                persistSessionOnly(session, state);
            }
            return result(session, state, gateBefore, List.of(), List.of(), List.of(), null);
        });
    }

    /** [6-1] 티어 해금 알림 문구 (게임 언어) */
    private String tierAlert(GameState state) {
        return "\n\n" + story.get(state.language(), "story.tier_alert");
    }

    /**
     * [7] 현재 모드(Rowan, Noa, 기본) 기준 코어 데이터 파생
     */
    private ArrayNode derivedCoreData(GameState state) {
        EasterEggLoreService.Mode mode = state.rowanEasterEggActive() ? EasterEggLoreService.Mode.ROWAN
                : state.easterEggActive() ? EasterEggLoreService.Mode.NOA : EasterEggLoreService.Mode.DEFAULT;
        return lore.apply(state.coreData(), mode, state.status().path("relationships"), state.profile(), state.seenMilestones(), state.language());
    }

    /**
     * [8] 서사 패스 요청 본문 구성
     */
    private ObjectNode narrativeBody(GameState state, String message, ArrayNode history, ArrayNode coreData, List<String> memories,
                                     List<NpcMemoryNotes.Note> npcNotes) {
        ObjectNode body = F.objectNode();
        body.put("language", state.language());   // 프롬프트 언어 (게임에 고정된 값)
        body.put("message", message);
        body.set("history", history);
        body.set("profile", state.profile());
        body.set("currentStatus", state.status());
        body.set("coreData", coreData);
        body.set("relationships", state.status().path("relationships"));
        body.set("tierOverrides", state.tierOverrides());
        body.set("cacheNames", state.cacheNames());
        body.set("cacheHashes", state.cacheHashes());
        body.put("isEasterEggActive", state.easterEggActive());
        body.put("isRowanEasterEggActive", state.rowanEasterEggActive());
        body.set("seenMilestones", strings(seenFor(state)));
        ArrayNode mem = F.arrayNode();
        memories.forEach(mem::add);
        body.set("relevantMemories", mem);
        ArrayNode notes = F.arrayNode();
        for (NpcMemoryNotes.Note n : npcNotes) notes.addObject().put("name", n.name()).put("memory", n.memory());
        body.set("npcMemoryNotes", notes);
        return body;
    }

    /**
     * [9] 상태 패스 요청 본문 구성
     */
    private ObjectNode statusBody(GameState state, String message, String narrativeText, String thinkingText, ArrayNode coreData, JsonNode sources) {
        ObjectNode body = F.objectNode();
        body.put("language", state.language());   // 프롬프트 언어 (게임에 고정된 값)
        body.put("message", message);
        body.put("narrativeText", narrativeText);
        body.put("thinkingText", thinkingText);
        body.set("profile", state.profile());
        body.set("currentStatus", state.status());
        body.set("coreData", coreData);
        body.set("cacheNames", state.cacheNames());
        body.set("cacheHashes", state.cacheHashes());
        body.set("sources", sources.isArray() ? sources : F.arrayNode());
        body.put("isEasterEggActive", state.easterEggActive());
        body.put("isRowanEasterEggActive", state.rowanEasterEggActive());
        body.set("seenMilestones", strings(seenFor(state)));
        return body;
    }

    /**
     * [10] 응답의 캐시 이름과 해시를 상태에 반영
     */
    private static void rememberCaches(GameState state, JsonNode response) {
        JsonNode names = response.path("cacheName");
        JsonNode hashes = response.path("cacheHash");
        if (names.isObject()) { state.cacheNames().set("narrative", names.path("narrative")); state.cacheNames().set("status", names.path("status")); }
        if (hashes.isObject()) { state.cacheHashes().set("narrative", hashes.path("narrative")); state.cacheHashes().set("status", hashes.path("status")); }
    }

    private record Applied(ObjectNode status, boolean tierUnlocked, List<String> unlockKeys, List<ObjectNode> events, ArrayNode logsToCompress) {}

    /**
     * [11] 상태 패스 성공 결과를 상태에 병합 (TS handleSend, handleRetryStatus 의 상태 패스 이후 구간 이식)
     *
     * 사망 NPC 제외 및 NPC id 보정, Noa 티어 해금 판정, 이스터에그 해금 키 산출, 프로토콜 전환 이벤트,
     * 오래된 서사 로그 분리, 코어 데이터 갱신 수행.
     *
     * @param narrativeForProtocol 모드 전환 문구 탐지 대상 서사
     * @param derivedCoreData NPC id 보정에 쓰는 파생 코어 데이터
     */
    private Applied applySuccess(GameState state, ObjectNode result, String narrativeForProtocol, ArrayNode derivedCoreData, int turnNo) {
        quill.afterNarrative(state, narrativeForProtocol, turnNo);   // 서버가 지시한 턴의 표지만 인정
        JsonNode previous = state.status();
        ObjectNode newStatus = (ObjectNode) result.get("status");
        List<String> newMilestones = new ArrayList<>();
        result.path("newMilestones").forEach(m -> newMilestones.add(m.stringValue()));
        state.addMilestones(newMilestones);

        // 사망자는 장면에서 제외, 모든 캐릭터에 고정 id 부여
        ArrayNode npcs = F.arrayNode();
        for (JsonNode n : newStatus.path("npcs")) if (!TurnLogic.isDead(n)) npcs.add(n);
        for (JsonNode n : npcs) {
            ObjectNode npc = (ObjectNode) n;
            String norm = TurnLogic.normalizeName(npc.path("name").asString(""));
            String id = null;
            for (JsonNode e : previous.path("npcs")) {
                if (TurnLogic.normalizeName(e.path("name").asString("")).equals(norm) && !e.path("id").asString("").isEmpty()) { id = e.path("id").asString(); break; }
            }
            if (id == null) id = CharacterNames.idOf(norm);
            if (id == null) {
                for (JsonNode c : derivedCoreData) if (TurnLogic.normalizeName(c.path("name").asString("")).equals(norm)) { id = c.path("id").asString(); break; }
            }
            if (id != null) npc.put("id", id);
        }
        newStatus.set("npcs", npcs);

        // Noa 티어는 나머지 능력치와 같은 임계값(GateRules.NOA_STATS)에서 해금
        double oldNoa = affinity(previous.path("relationships"), "noa");
        double newNoa = affinity(newStatus.path("relationships"), "noa");
        double newRowan = affinity(newStatus.path("relationships"), "rowan");
        boolean tierUnlocked = newNoa >= GateRules.NOA_STATS && oldNoa < GateRules.NOA_STATS;
        if (tierUnlocked) state.tierOverrides().put("noa", "70");

        List<String> unlockKeys = new ArrayList<>();
        if (newNoa >= 1000) unlockKeys.add(UserUnlock.EASTER_EGG_NOA);
        if (newRowan >= 1000) unlockKeys.add(UserUnlock.EASTER_EGG_ROWAN);

        List<ObjectNode> events = new ArrayList<>();
        TurnLogic.ProtocolChange change = TurnLogic.protocolChange(narrativeForProtocol);
        if (change.rowanOn()) {
            state.rowanEasterEggActive(true);
            state.easterEggActive(false);
            events.add(event("TRANSITION", "ROWAN"));
        } else if (change.noaOn()) {
            state.easterEggActive(true);
            state.rowanEasterEggActive(false);
            events.add(event("TRANSITION", "NOA"));
        }
        if (change.rowanOff()) { state.rowanEasterEggActive(false); events.add(event("DEACTIVATED", "ROWAN")); }
        if (change.noaOff()) { state.easterEggActive(false); events.add(event("DEACTIVATED", "NOA")); }

        // 오래된 로그 묶음은 백그라운드에서 장기 기억으로 요약하고 현재 로그에서 제거
        ArrayNode toCompress = null;
        ArrayNode log = newStatus.path("narrativeLog").isArray() ? (ArrayNode) newStatus.get("narrativeLog") : null;
        if (log != null && log.size() >= LOG_COMPRESSION_BATCH) {
            toCompress = F.arrayNode();
            ArrayNode remaining = F.arrayNode();
            for (int i = 0; i < log.size(); i++) (i < LOG_COMPRESSION_BATCH ? toCompress : remaining).add(log.get(i));
            newStatus.set("narrativeLog", remaining);
        }

        JsonNode live = newStatus.get("liveCoreData");
        if (live != null && live.isArray()) {
            state.coreData((ArrayNode) live.deepCopy());
        } else {
            String cyberware = newStatus.path("cyberware").asString("");
            String mapped = CharacterNames.idOf(state.playerName());
            for (JsonNode e : state.coreData()) {
                String eid = e.path("id").asString("");
                if (eid.equals("player") || (mapped != null && eid.equals(mapped)) || e.path("name").asString("").equals(state.playerName())) {
                    ((ObjectNode) e).put("gear", cyberware);
                }
            }
        }
        quill.growTier(state, newStatus);
        state.status(newStatus);
        NpcMemoryReconciler.reconcile(state, previous.path("npcMemory"), System.currentTimeMillis());   // 같은 인물의 중복 기억은 최신 하나만 남김
        return new Applied(newStatus, tierUnlocked, unlockKeys, events, toCompress);
    }

    /**
     * [12] 관계 목록에서 대상 호감도 조회
     *
     * @return 대상이 없으면 0
     */
    private static double affinity(JsonNode relationships, String id) {
        for (JsonNode r : relationships) if (id.equals(r.path("targetId").asString(null))) return r.path("affinity").asDouble(0);
        return 0;
    }

    /**
     * [13] 클라이언트 전달용 이벤트 객체 생성
     */
    private static ObjectNode event(String type, String target) {
        ObjectNode e = F.objectNode();
        e.put("type", type);
        e.put("target", target);
        return e;
    }

    /** 이번 턴에 주입한 장기 기억 (프롬프트 문자열과 개발자 모니터용 상세). */
    private record Recall(List<String> memories, ArrayNode details, int queryTokens) {
        static Recall none() { return new Recall(List.of(), F.arrayNode(), 0); }
    }

    /**
     * [14] 장기 기억 벡터 검색
     *
     * 최근 대화 기록에 이미 있는 턴은 점수 기준과 개수 제한보다 먼저 후보에서 뺀다. 이전 방식으로 저장돼 상태 블록이 붙은 기억은
     * 주입할 때 잘라낸다. 검색 실패 시 기억 없이 턴을 계속 진행 (예외 전파 금지).
     *
     * @return "[PLAY LOG]" 또는 "[SYSTEM LOG]" 접두 기억 문자열 목록과 개발자 모니터용 상세(점수, 미리보기)
     */
    private Recall retrieve(long userId, String sessionId, String effective, ArrayNode history) {
        try {
            String query = TurnLogic.retrievalQuery(effective);
            List<Double> embedding = gemini.generateEmbedding(query);
            if (embedding.isEmpty()) return Recall.none();
            usageRecorder.recordEmbedding(userId, sessionId, query);   // 검색 질의 임베딩 비용
            int queryTokens = usageRecorder.embeddingTokens(query);
            double[] q = embedding.stream().mapToDouble(Double::doubleValue).toArray();

            List<String> historyTexts = new ArrayList<>();
            for (JsonNode h : history) historyTexts.add(h.path("parts").path(0).path("text").asString(""));
            List<ScoredMemory> hits = vectors.searchMemories(userId, sessionId, q, rag.getLimit(), rag.getMinScore(), rag.getScoreMargin(),
                    content -> TurnLogic.isInRecentHistory(content, historyTexts));

            List<String> memories = new ArrayList<>();
            ArrayNode details = F.arrayNode();
            for (ScoredMemory hit : hits) {
                String body = TurnLogic.cleanOldHistory(hit.content());
                memories.add("[" + (hit.role().equals("user") ? "PLAY LOG" : "SYSTEM LOG") + "] " + body);
                ObjectNode d = details.addObject();
                d.put("id", hit.id());
                d.put("score", Math.round(hit.score() * 1000) / 1000.0);
                d.put("chars", body.length());
                d.put("preview", preview(body));
            }
            return new Recall(memories, details, queryTokens);
        } catch (RuntimeException e) {
            log.warn("Memory search failed, the turn goes on without it: {}", e.getMessage());
            return Recall.none();
        }
    }

    /** [14-1] 기억 본문 미리보기 (사용자 입력 줄 앞 40자) */
    private static String preview(String body) {
        String line = body.startsWith("[USER] ") ? body.substring(7) : body;
        int nl = line.indexOf('\n');
        if (nl >= 0) line = line.substring(0, nl);
        return line.length() > 40 ? line.substring(0, 40) + "…" : line;
    }

    /**
     * [15] 턴 종료 후처리 (백그라운드)
     *
     * 턴을 임베딩해 장기 기억에 저장하고, 압축 대상 로그가 있으면 요약 예약.
     * 게임이 중간에 삭제되면 저장 취소 및 이미 저장한 기억 회수.
     */
    private void afterTurn(long userId, String sessionId, String message, String content, Applied applied) {
        background.run("memory", () -> {
            // 응답 생성 또는 임베딩 중 게임이 삭제될 수 있음: 삭제됐으면 저장 취소
            if (!sessions.existsById(sessionId)) return;
            String turn = TurnLogic.memoryTurn(message, content);
            List<Double> embedding = gemini.generateEmbedding(turn);
            if (!embedding.isEmpty()) usageRecorder.recordEmbedding(userId, sessionId, turn);   // 저장 임베딩 비용 (호출이 나간 뒤에는 저장 취소여도 기록)
            if (embedding.isEmpty() || !sessions.existsById(sessionId)) return;
            vectors.save(userId, new SaveVectorRequest("turn_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 7),
                    sessionId, "turn", turn, embedding, (double) System.currentTimeMillis()));
            // 저장 중 삭제된 경우 기억 회수 (남은 잔여분은 야간 정리 작업이 처리)
            if (!sessions.existsById(sessionId)) vectors.clear(userId, sessionId);
        });
        if (applied.logsToCompress() != null) compressor.schedule(userId, sessionId, applied.logsToCompress());
    }

    /**
     * [16] Rowan 모드 중 Noa 금지어 포함 여부 판정
     *
     * 플레이어 이름이 Noa면 차단하지 않음.
     */
    private boolean isBlockedByRowan(GameState state, String message) {
        if (!state.rowanEasterEggActive() || CharacterNames.is(state.playerName(), "noa")) return false;
        String lower = message.toLowerCase();
        return data.forLanguage(state.language()).forbiddenNoaTerms().stream().anyMatch(w -> CharacterNames.mentions(lower, w.toLowerCase()));
    }

    /**
     * [17] Rowan 검열 턴 처리 (모델 호출 없음)
     *
     * Rowan 모드 중 Noa 언급은 차단 경고 메시지로 대체하고 격분 플래그 설정. turnNo 는 증가시키지 않는다.
     */
    private ObjectNode blockedTurn(GameSession session, GameState state, List<GameMessage> stored, String message, GateState gateBefore) {
        List<String> warnings = data.forLanguage(state.language()).rowanInputWarnings();
        String warning = warnings.get(ThreadLocalRandom.current().nextInt(warnings.size()));
        int seq = nextSeq(stored);
        GameMessage user = new GameMessage(session.getId(), seq, "user", message);
        GameMessage model = new GameMessage(session.getId(), seq + 1, "model",
                ErrorTexts.text(state.language(), "error.rowan_blocked", Map.of("warning", warning)));
        state.rowanFuryTriggered(true);
        persist(session, state, session.getTurnNo(), List.of(user, model), List.of());
        return result(session, state, gateBefore, List.of(user, model), List.of(), List.of(), null);
    }

    /**
     * [18] 모델 호출 실패 턴 처리
     *
     * 두 메시지를 error 로 표시해 저장 (서사 히스토리에서 제외). 세션 상태와 turnNo 는 유지.
     */
    private ObjectNode failedTurn(GameSession session, GameState state, List<GameMessage> stored, String message, RuntimeException cause) {
        log.error("Turn failed", cause);
        ObjectNode error = turnError(cause, state.language());
        int seq = nextSeq(stored);
        GameMessage user = new GameMessage(session.getId(), seq, "user", message).error(true);
        GameMessage model = new GameMessage(session.getId(), seq + 1, "model",
                ErrorTexts.text(state.language(), "error.turn_failed", Map.of("error", error.path("message").asString("Unknown"))))
                .error(true).status(ClientViewService.snapshot(state.status()).toString());
        stamp(session, state, List.of(user, model));
        tx.executeWithoutResult(s -> { messages.save(user); messages.save(model); });
        GameSession reloaded = sessionService.load(session.getUserId(), session.getId());
        return result(reloaded, GameState.parse(reloaded.getState()), ClientViewService.gate(reloaded, GameState.parse(reloaded.getState())),
                List.of(user, model), List.of(), List.of(), error);
    }

    /**
     * [19] 예외를 클라이언트 오류 객체(message, code)로 변환
     */
    private static ObjectNode turnError(RuntimeException e, String lang) {
        GeminiFailure failure = GeminiFailure.of(e, CallerKey.isUser());   // 이용자 키 문맥이면 키 문제 전용 코드로 매핑
        ObjectNode n = F.objectNode();
        String detail = e instanceof ApiException a && a.key() != null ? ErrorTexts.text(lang, a.key(), a.args()) : e.getMessage();
        n.put("message", failure != null ? ErrorTexts.text(lang, failure.key(), null) : detail != null ? detail : "Unknown");
        if (failure != null) n.put("code", failure.code());
        return n;
    }

    /**
     * [20] 세션, 메시지, 해금 키를 한 트랜잭션으로 저장
     *
     * 해금 키는 중복 저장하지 않는다.
     *
     * @param toSave 저장할 메시지 (gate 스냅샷 기록)
     * @throws ApiException 낙관적 락 충돌(다른 곳에서 먼저 진행) 시 409
     */
    private void persist(GameSession session, GameState state, int turnNo, List<GameMessage> toSave, List<String> unlockKeys) {
        persist(session, state, turnNo, toSave, unlockKeys, List.of());
    }

    /**
     * [20-1] 세션, 메시지, 해금 키 저장과 타이틀 테마 기록
     *
     * 새로 해금한 이스터에그와 이미 해금한 이스터에그의 모드 전환(TRANSITION)은 발동으로 보고 타이틀 테마를 그 테마로 기록한다.
     * 한 번에 둘이 겹치면 Rowan를 나중에 기록해 Rowan가 우선한다.
     *
     * @param themeTriggers 이번 턴에 모드 전환이 일어난 테마 (NOA, ROWAN)
     */
    private void persist(GameSession session, GameState state, int turnNo, List<GameMessage> toSave, List<String> unlockKeys, List<String> themeTriggers) {
        session.update(state.toJson(), turnNo);
        stamp(session, state, toSave);
        try {
            tx.executeWithoutResult(s -> {
                toSave.forEach(messages::save);
                sessions.save(session);
                List<String> themes = new ArrayList<>();
                for (String key : unlockKeys) {
                    UserUnlock.Key k = new UserUnlock.Key(session.getUserId(), key);
                    if (!unlocks.existsById(k)) {
                        unlocks.save(new UserUnlock(session.getUserId(), key));
                        String theme = ProgressService.themeOfUnlock(key);
                        if (theme != null) themes.add(theme);
                    }
                }
                themes.addAll(themeTriggers);
                themes.sort(java.util.Comparator.comparingInt(th -> ProgressService.THEME_ROWAN.equals(th) ? 1 : 0));
                long now = System.currentTimeMillis();
                for (String theme : themes) progress.recordTitleTheme(session.getUserId(), theme, now);
            });
        } catch (OptimisticLockingFailureException e) {
            throw ApiException.of(HttpStatus.CONFLICT, "error.game_advanced_elsewhere");
        }
    }

    /**
     * [21] 턴 종료 시점 gate 스냅샷을 메시지에 기록
     *
     * 내보내기 시 메시지별로 자기 시점의 gate 로 마스킹하기 위함.
     */
    private static void stamp(GameSession session, GameState state, List<GameMessage> toSave) {
        if (toSave.isEmpty()) return;
        String gate = ClientViewService.gate(session, state).snapshot();
        toSave.forEach(m -> m.gate(gate));
    }

    /** [20-2] 이번 턴의 모드 전환 이벤트에서 타이틀 테마 후보 추출 (TRANSITION 의 대상) */
    private static List<String> themeTriggers(List<ObjectNode> events) {
        List<String> out = new ArrayList<>();
        for (ObjectNode e : events) {
            if ("TRANSITION".equals(e.path("type").asString(""))) out.add(e.path("target").asString(""));
        }
        return out;
    }

    private void persistSessionOnly(GameSession session, GameState state) {
        persist(session, state, session.getTurnNo(), List.of(), List.of());
    }

    /**
     * [22] 턴 결과 응답 조립 (델타 뷰와 팝업, 이벤트, 오류)
     */
    private ObjectNode result(GameSession session, GameState state, GateState gateBefore, List<GameMessage> appended,
                              List<MilestonePopups.Popup> milestones, List<?> events, ObjectNode error) {
        GateState gateAfter = ClientViewService.gate(session, state);
        ObjectNode out = views.delta(session, state, appended, ClientViewService.gateDiffers(gateBefore, gateAfter));
        ArrayNode p = F.arrayNode();
        for (MilestonePopups.Popup popup : milestones) {
            ObjectNode n = F.objectNode();
            n.put("source", popup.source().name());
            n.put("text", popup.text());
            p.add(n);
        }
        out.set("popups", p);
        ArrayNode e = F.arrayNode();
        events.forEach(ev -> e.add((JsonNode) ev));
        out.set("events", e);
        if (error != null) out.set("turnError", error);
        return out;
    }

    private ObjectNode guarded(String sessionId, Supplier<ObjectNode> action) {
        return guard.run(sessionId, action);
    }

    /**
     * [22-1] 개발자 턴의 모델 요청 원문 저장 (수집 중일 때만)
     *
     * 실행이 끝나면 가장 마지막 모델 메시지에 연결해 저장한다. 저장 실패는 턴에 영향을 주지 않는다.
     */
    private ObjectNode capturing(String sessionId, Supplier<ObjectNode> action) {
        try {
            return action.get();
        } finally {
            if (PromptCapture.active()) {
                try {
                    List<PromptCapture.Pass> passes = PromptCapture.drain();
                    Optional<Integer> last = passes.isEmpty() ? Optional.empty() : messages.maxSeq(sessionId);
                    if (last.isPresent()) promptStore.save(sessionId, last.get(), passes);
                } catch (RuntimeException e) {
                    log.warn("요청 원문 저장 실패 (턴에는 영향 없음): {}", e.getMessage());
                }
            }
        }
    }

    /**
     * [23] 서사 히스토리 대상 메시지 추출
     *
     * 오류 메시지와 환영 메시지(seq 0) 제외.
     */
    private static List<TurnLogic.Turn> turns(List<GameMessage> stored) {
        List<TurnLogic.Turn> turns = new ArrayList<>();
        for (GameMessage m : stored) {
            if (m.isError() || m.getSeq() == 0) continue;
            turns.add(new TurnLogic.Turn(m.getRole(), m.getContent(), m.getThinking()));
        }
        return turns;
    }

    /**
     * [24] 다음 메시지 seq 계산
     */
    private static int nextSeq(List<GameMessage> stored) {
        return stored.isEmpty() ? 0 : stored.get(stored.size() - 1).getSeq() + 1;
    }

    /**
     * [25] 문자열 목록을 JSON 배열로 변환
     */
    /** 모델 요청 본문에 실을 마일스톤: 저장된 마일스톤에 Quill 이벤트의 임시 지시 키를 더한다 (저장하지 않음) */
    private List<String> seenFor(GameState state) {
        List<String> keys = new ArrayList<>(state.seenMilestones());
        keys.addAll(quill.promptKeys(state));
        return keys;
    }

    private static ArrayNode strings(List<String> list) {
        ArrayNode a = F.arrayNode();
        list.forEach(a::add);
        return a;
    }

    private static JsonNode json(String text) {
        return tools.jackson.databind.json.JsonMapper.builder().build().readTree(text);
    }

    /**
     * [26] 서사 패스 토큰 사용량 집계 (개발자 패널 표시 형식)
     *
     * usage 가 객체가 아니면 빈 객체 반환.
     */
    private ObjectNode usageOfPass1(JsonNode u, Recall recall, int compressedCount, int pruned, int total) {
        int memories = recall.memories().size();
        ObjectNode n = F.objectNode();
        if (!u.isObject()) return n;
        int prompt = u.path("promptTokenCount").asInt(0);
        int out = u.path("candidatesTokenCount").asInt(0);
        int thought = u.path("thoughtTokenCount").asInt(0);
        int cached = u.path("cachedContentTokenCount").asInt(0);
        n.put("promptTokens", prompt);
        n.put("candidatesTokens", out);
        n.put("thoughtTokens", thought);
        n.put("totalTokens", u.path("totalTokenCount").asInt(0));
        n.put("cacheUsed", cached > 0);
        n.put("vectorUsed", memories > 0);
        n.put("relevantMemoriesCount", memories);
        n.set("memoryHits", recall.details());                 // 주입된 기억별 점수와 미리보기 (개발자 모니터)
        n.put("compressedMemoriesCount", compressedCount);     // 압축 기억 주입 건수
        n.put("cachedTokens", cached);
        n.put("prunedNpcsCount", pruned);
        n.put("totalNpcsCount", total);
        ObjectNode pass1 = n.putObject("pass1");
        pass1.put("input", prompt);
        pass1.put("output", out);
        pass1.put("thought", thought);
        pass1.put("cached", cached);   // 패스별 캐시 적중 토큰 (개발자 모니터)
        if (u.has("elapsedMs")) pass1.put("elapsedMs", u.path("elapsedMs").asLong());   // 패스별 모델 호출 소요 시간
        putCost(pass1, data.narrativeModel(), u);
        putEmbedding(n, recall.queryTokens(), 0);
        ObjectNode emb = (ObjectNode) n.get("embedding");
        n.put("totalCostKrw", Math.round((pass1.path("costKrw").asDouble(0) + emb.path("costKrw").asDouble(0)) * 10d) / 10d);
        n.put("totalCostUsd", Math.round((pass1.path("costUsd").asDouble(0) + emb.path("costUsd").asDouble(0)) * 1_000_000d) / 1_000_000d);
        n.put("totalCacheSavedKrw", pass1.path("cacheSavedKrw").asDouble(0));
        return n;
    }

    /**
     * [27] 서사 패스 사용량에 상태 패스 사용량 합산
     *
     * 서사 사용량이 없거나 상태 사용량이 객체가 아니면 원본 그대로 반환.
     */
    private ObjectNode withPass2(ObjectNode usage, JsonNode u, String savedMemory) {
        if (!usage.has("promptTokens") || !u.isObject()) return usage;
        ObjectNode n = usage.deepCopy();
        int prompt = u.path("promptTokenCount").asInt(0);
        int out = u.path("candidatesTokenCount").asInt(0);
        int thought = u.path("thoughtTokenCount").asInt(0);
        int cached = u.path("cachedContentTokenCount").asInt(0);
        n.put("promptTokens", n.path("promptTokens").asInt(0) + prompt);
        n.put("candidatesTokens", n.path("candidatesTokens").asInt(0) + out);
        n.put("thoughtTokens", n.path("thoughtTokens").asInt(0) + thought);
        n.put("totalTokens", n.path("totalTokens").asInt(0) + u.path("totalTokenCount").asInt(0));
        n.put("cachedTokens", n.path("cachedTokens").asInt(0) + cached);
        n.put("cacheUsed", n.path("cacheUsed").asBoolean(false) || cached > 0);
        ObjectNode pass2 = n.putObject("pass2");
        pass2.put("input", prompt);
        pass2.put("output", out);
        pass2.put("thought", thought);
        pass2.put("cached", cached);
        if (u.has("elapsedMs")) pass2.put("elapsedMs", u.path("elapsedMs").asLong());
        putCost(pass2, data.statusModel(), u);
        putEmbedding(n, n.path("embedding").path("queryTokens").asInt(0), usageRecorder.embeddingTokens(savedMemory));   // 저장 임베딩은 호출 전이라 같은 식의 추정치
        JsonNode emb = n.get("embedding");
        n.put("totalCostKrw", Math.round((n.path("pass1").path("costKrw").asDouble(0) + pass2.path("costKrw").asDouble(0) + emb.path("costKrw").asDouble(0)) * 10d) / 10d);
        n.put("totalCostUsd", Math.round((n.path("pass1").path("costUsd").asDouble(0) + pass2.path("costUsd").asDouble(0) + emb.path("costUsd").asDouble(0)) * 1_000_000d) / 1_000_000d);
        n.put("totalCacheSavedKrw", Math.round((n.path("pass1").path("cacheSavedKrw").asDouble(0) + pass2.path("cacheSavedKrw").asDouble(0)) * 10d) / 10d);
        return n;
    }

    /**
     * [28] 패스 사용량 객체에 모델 이름과 서버가 계산한 추정 비용 추가
     *
     * 화면(개발자 모니터)은 단가표를 갖지 않고 이 값을 그대로 보여준다. usage_log 에 기록되는 비용과 같은 식(Pricing)으로 계산한다.
     */
    private void putCost(ObjectNode pass, String model, JsonNode usage) {
        long micro = usageRecorder.costMicroUsd(model, usage);
        pass.put("model", model);
        pass.put("costUsd", micro / 1_000_000d);
        pass.put("costKrw", usageRecorder.toKrwTenths(micro));
        pass.put("cacheSavedKrw", usageRecorder.toKrwTenths(usageRecorder.cacheSavedMicroUsd(model, usage)));
    }

    /**
     * [29] 사용량 객체에 임베딩(검색 질의와 저장) 토큰 추정치와 비용 설정
     *
     * usage_log 에 기록되는 임베딩 비용과 같은 식(글자 수로 추정한 토큰 x 임베딩 단가)으로 서버가 계산한다.
     */
    private void putEmbedding(ObjectNode usage, int queryTokens, int saveTokens) {
        long micro = usageRecorder.embeddingCostMicroUsd(queryTokens + saveTokens);
        ObjectNode e = usage.putObject("embedding");
        e.put("model", GeminiService.EMBEDDING_MODEL);
        e.put("queryTokens", queryTokens);
        e.put("saveTokens", saveTokens);
        e.put("costUsd", micro / 1_000_000d);
        e.put("costKrw", usageRecorder.toKrwTenths(micro));
    }
}
