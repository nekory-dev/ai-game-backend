package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.entity.UserUnlock;
import dev.abandoned.aigame.game.session.logic.EasterEggLoreService;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.game.session.repository.UserUnlockRepository;
import dev.abandoned.aigame.security.AuthUser;
import dev.abandoned.aigame.ui.UiTextService;
import dev.abandoned.aigame.view.ClientViewAssembler;
import dev.abandoned.aigame.view.GateRules;
import dev.abandoned.aigame.view.GateState;
import dev.abandoned.aigame.view.StatusBlockParser;
import java.util.List;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게임 상태를 클라이언트용 JSON 으로 변환. 플레이어가 아직 알아선 안 되는 정보는 가린다.
 * 세션이 클라이언트 JSON 이 되는 유일한 경로이므로 노출 사고는 여기서만 막으면 된다.
 */
@Service
public class ClientViewService {

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final EasterEggLoreService lore;
    private final GameMessageRepository messages;
    private final UserUnlockRepository unlocks;
    private final GalleryService gallery;
    private final UiTextService texts;
    private final dev.abandoned.aigame.game.GameData data;

    public ClientViewService(EasterEggLoreService lore, GameMessageRepository messages, UserUnlockRepository unlocks, GalleryService gallery, UiTextService texts, dev.abandoned.aigame.game.GameData data) {
        this.lore = lore;
        this.messages = messages;
        this.unlocks = unlocks;
        this.gallery = gallery;
        this.texts = texts;
        this.data = data;
    }

    /**
     * [1] 세션 상태에서 공개 게이트(GateState) 산출
     *
     * @param session 대상 세션 (salt 사용)
     * @param state 현재 게임 상태
     * @return 마일스톤, 이스터에그 모드 기준 게이트
     */
    public static GateState gate(GameSession session, GameState state) {
        return GateState.from(state.status(), state.seenMilestones(), state.playerName(),
                state.rowanEasterEggActive(), state.easterEggActive(), session.getSalt());
    }

    /**
     * [2] 전체 게임 화면 JSON 생성 (메시지는 DB 에서 전부 조회)
     *
     * @return 현재 게이트로 가린 전체 뷰
     */
    public ObjectNode view(GameSession session, GameState state) {
        return view(session, state, messages.findAllOf(session.getId()));
    }

    /**
     * [3] 전체 게임 화면 JSON 생성 (메시지 목록 직접 전달)
     *
     * @param stored 화면에 실을 저장 메시지 목록
     * @return 현재 게이트로 가린 전체 뷰
     */
    public ObjectNode view(GameSession session, GameState state, List<GameMessage> stored) {
        GateState gate = gate(session, state);
        ObjectNode view = base(session, state, gate);
        ArrayNode list = F.arrayNode();
        for (GameMessage m : stored) list.add(message(m, gate));
        view.set("messages", list);
        addGameOver(view, state, stored, gate);
        return view;
    }

    /**
     * [4] 턴 결과 뷰 생성 (이전 메시지 제외, 새 메시지만 appended 로 전달)
     *
     * 해금으로 이전 메시지의 가림 상태가 바뀌므로 gateChanged 가 true 면 클라이언트가 전체 뷰를 다시 읽어야 한다.
     *
     * @param appended 이번 턴에 추가된 메시지
     * @param gateChanged 게이트 변경 여부
     */
    public ObjectNode delta(GameSession session, GameState state, List<GameMessage> appended, boolean gateChanged) {
        GateState gate = gate(session, state);
        ObjectNode view = base(session, state, gate);
        ArrayNode list = F.arrayNode();
        for (GameMessage m : appended) list.add(message(m, gate));
        view.set("appended", list);
        view.put("gateChanged", gateChanged);
        addGameOver(view, state, appended, gate);
        return view;
    }

    /**
     * [5] 게이트 변경 여부 판정 (화면에 표시되는 플래그 기준 비교)
     *
     * @return 플레이어에게 보이는 항목이 달라졌으면 true
     */
    public static boolean gateDiffers(GateState before, GateState after) {
        return !gateFlags(before).equals(gateFlags(after));
    }

    /**
     * [5-1] 인물 카드에 영문 이름(보조 표기)과 나이 비고를 붙인다
     *
     * 세션 상태에는 저장하지 않고 보는 시점에만 붙인다 (AI 가 만드는 코어 데이터에 섞이지 않음). 이름이 잠긴 Noa는 이름이 공개될 때까지 붙이지 않고,
     * 옛 형식으로 저장된 세션처럼 이름에 영문이 이미 들어 있으면 중복해서 붙이지 않는다.
     */
    private void attachNames(ObjectNode entry, GateState gate, GameState state) {
        String id = entry.path("id").asString("");
        if (entry.path(ClientViewAssembler.MARKER).asBoolean(false)) {
            if (!GateRules.noaNameUnlocked(gate)) return;
            id = "noa";
        }
        String name = entry.path("name").asString("");
        dev.abandoned.aigame.game.GameData gameData = data.forLanguage(state.language());   // 나이 비고와 영문 이름은 게임 언어의 인물 데이터
        String english = gameData.englishNameOf(id);
        if (english == null) english = state.englishNameFor(name);   // 플레이어, 추가, 승격 인물 (입력 화면이나 승격 때 받은 영문 이름)
        if (english == null && CharacterNames.idOf(name) != null) english = gameData.englishNameOf(CharacterNames.idOf(name));   // 프리셋으로 시작한 플레이어 항목
        if (english != null && CharacterNames.showsEnglishAside(state.language()) && !entry.path("name").asString("").toLowerCase(java.util.Locale.ROOT).contains(english.toLowerCase(java.util.Locale.ROOT))) entry.put("englishName", english);
        if (english != null && CharacterNames.showsEnglishName(state.language())) entry.put("displayName", english);   // 화면에 보일 이름 (name 은 식별자, Noa는 이름 공개 전 위에서 이미 제외)
        String kanji = gameData.kanjiNameOf(id);
        if (kanji != null) entry.put("kanjiName", kanji);   // 일본어 인물 도감에만 보이는 한자 이름 (AI 에는 보내지 않음)
        String note = gameData.ageNoteOf(id);
        if (note != null) entry.put("ageNote", note);
    }

    /**
     * [6] 뷰 공통부 조립 (프로필, 코어 데이터, 갤러리, 상태, 플래그)
     *
     * 코어 데이터는 coreData 로 한 번만 내려야 하므로 status 의 liveCoreData 는 제거한다.
     */
    private ObjectNode base(GameSession session, GameState state, GateState gate) {
        ObjectNode view = F.objectNode();
        view.put("sessionId", session.getId());
        view.put("turnNo", session.getTurnNo());
        view.put("language", state.language());
        view.set("profile", state.profile().deepCopy());

        EasterEggLoreService.Mode mode = state.rowanEasterEggActive() ? EasterEggLoreService.Mode.ROWAN
                : state.easterEggActive() ? EasterEggLoreService.Mode.NOA : EasterEggLoreService.Mode.DEFAULT;
        ArrayNode derived = lore.apply(state.coreData(), mode, state.status().path("relationships"), state.profile(), state.seenMilestones(), state.language());
        ArrayNode shown = ClientViewAssembler.coreData(derived, gate);
        for (JsonNode entry : shown) if (entry instanceof ObjectNode o) attachNames(o, gate, state);
        view.set("coreData", shown);
        view.set("coreIds", gallery.coreIds(session, state));
        view.set("nameToId", gallery.nameToId(session, state));
        view.set("extraNpcs", gallery.extraNpcs(session, state, shown));
        view.set("manual", gallery.manual(state));
        view.set("rowanEvaluations", gallery.rowanEvaluations(session, state, derived));
        view.set("rowanInsults", gallery.rowanInsults(session, state, derived));

        ObjectNode status = state.status().deepCopy();
        status.remove("liveCoreData");      // coreData 로 이미 내려줌
        view.set("status", ClientViewAssembler.status(status, gate));

        ObjectNode flags = flags(session, state);
        view.set("flags", flags);
        view.set("gate", gateFlags(gate));
        String lang = texts.resolve(state.language());   // 게임에 고정된 언어
        ObjectNode shownTexts = secretTexts(gate, flags, lang);
        if (state.quillPending()) {
            // 선택 대기 중에만 내려가는 입력 선택 (프런트엔드는 입력창 대신 선택 버튼을 그린다), 이름 없는 중립 문구
            view.put("pendingChoice", "ASK");
            texts.gated(lang, "choice.").forEach(shownTexts::put);
        }
        view.set("texts", shownTexts);
        return view;
    }

    /**
     * [7] 텍스트 내보내기용 스토리 생성 (메시지마다 해당 턴의 게이트로 가림)
     *
     * 화면 채팅은 현재 게이트로 읽지만 내보내기는 메시지를 만든 턴의 게이트로 가린다. 이전 턴에서 가려졌던 내용은 계속 가려지고 해금 턴부터 공개된다.
     * 저장된 게이트가 없는 옛 행은 자기 status 스냅샷으로 게이트를 추정하고 (이름 공개 마일스톤 제외, 모드는 현재 값),
     * 게이트 없는 메시지(사용자 메시지)는 바로 다음 메시지의 게이트를 따른다.
     */
    public ObjectNode export(GameSession session, GameState state) {
        List<GameMessage> stored = messages.findAllOf(session.getId());
        GateState[] gates = new GateState[stored.size()];
        GateState next = gate(session, state);
        for (int i = stored.size() - 1; i >= 0; i--) {
            GameMessage m = stored.get(i);
            if (m.getGateJson() != null) next = GateState.fromSnapshot(m.getGateJson(), session.getSalt());
            else if (m.getStatus() != null) {
                // 이름은 해당 턴의 호감도(150)로만 공개 판정. 현재의 이름 공개 마일스톤을 쓰면 이전 턴 전체에 노출된다
                java.util.Set<String> milestones = new java.util.HashSet<>(state.seenMilestones());
                milestones.remove(GateRules.NOA_NAME_REVEALED);
                next = GateState.from(MAPPER.readTree(m.getStatus()), milestones, state.playerName(),
                        state.rowanEasterEggActive(), state.easterEggActive(), session.getSalt());
            }
            gates[i] = next;
        }
        ObjectNode out = F.objectNode();
        ArrayNode list = out.putArray("messages");
        for (int i = 0; i < stored.size(); i++) {
            ObjectNode n = list.addObject();
            n.put("role", stored.get(i).getRole());
            String masked = ClientViewAssembler.text(stored.get(i).getContent(), gates[i]);
            n.put("content", GameState.DEFAULT_LANGUAGE.equals(state.language()) ? masked
                    : StatusBlockParser.localizeLabels(masked, key -> texts.text(state.language(), key)));   // 한국어가 아닌 게임은 상태 블록 라벨도 게임 언어로
        }
        return out;
    }

    /**
     * [8] 게임 오버 정보(gameOver) 추가 (사망 또는 정신 붕괴 시)
     *
     * 체력 또는 신경 안정도가 0 이하일 때만 추가한다. 표시 문장은 마지막 모델 스토리에서 상태 줄([, - 로 시작)을 뺀 본문.
     */
    private void addGameOver(ObjectNode view, GameState state, List<GameMessage> messages, GateState gate) {
        double vitality = state.status().path("vitality").asDouble(1);
        double stability = state.status().path("neuralStability").asDouble(1);
        if (vitality > 0 && stability > 0) return;
        ObjectNode over = F.objectNode();
        over.put("reason", texts.text(state.language(), vitality <= 0 ? "story.death_title" : "story.insanity_title"));
        String context = "";
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (!messages.get(i).getRole().equals("model") || messages.get(i).isError()) continue;
            StringBuilder kept = new StringBuilder();
            // 본문 끝의 상태 블록(인물 목록, 관계, 신경 링크 줄)은 제외하고 이야기 본문만 쓴다
            String narrative = StatusBlockParser.split(messages.get(i).getContent(), java.util.Set.of()).narrative();
            for (String line : narrative.split("\n", -1)) {
                String t = line.strip();
                if (!t.startsWith("[") && !t.startsWith("-")) kept.append(kept.isEmpty() ? "" : "\n").append(line);
            }
            context = kept.toString().strip();
            break;
        }
        over.put("context", ClientViewAssembler.text(context.isEmpty() ? texts.text(state.language(), "story.death_context") : context, gate));
        view.set("gameOver", over);
    }

    /**
     * [8-1] 조건부 문구 조립: 해금 또는 이벤트 조건을 만족한 영역의 문구만 포함
     *
     * Rowan 모드(secret.rowan), Noa 모드(secret.noa), 두 모드 공통(secret.egg)은 계정 해금 또는 현재 모드 활성,
     * Echo(secret.echo)는 Alex이 직접 마주친 뒤, Rowan의 비밀 메일(secret.mail)은 Rowan 호감도 299 이상일 때만 내려간다.
     * 조건을 만족하지 않으면 키 자체가 내려가지 않는다.
     */
    private ObjectNode secretTexts(GateState gate, ObjectNode flags, String lang) {
        boolean rowan = flags.path("isRowanEasterEggUnlocked").asBoolean(false) || flags.path("isRowanEasterEggActive").asBoolean(false);
        boolean noa = flags.path("isEasterEggUnlocked").asBoolean(false) || flags.path("isEasterEggActive").asBoolean(false);
        ObjectNode out = F.objectNode();
        if (rowan) texts.gated(lang, "secret.rowan.").forEach(out::put);
        if (noa) texts.gated(lang, "secret.noa.").forEach(out::put);
        if (rowan || noa) texts.gated(lang, "secret.egg.").forEach(out::put);
        if (GateRules.echoVisible(gate)) texts.gated(lang, "secret.echo.").forEach(out::put);
        if (gate.affinityOf("rowan") >= 299) texts.gated(lang, "secret.mail.").forEach(out::put);
        return out;
    }

    /**
     * [9] 클라이언트 플래그 조립 (프리셋, 이스터에그 모드, 해금 여부, 2차 패스 실패 상태)
     */
    private ObjectNode flags(GameSession session, GameState state) {
        ObjectNode f = F.objectNode();
        f.put("presetProfile", gallery.isPresetName(state.playerName()));
        f.put("selfIsHidden", CharacterNames.is(state.playerName(), "noa"));
        f.put("isEasterEggActive", state.easterEggActive());
        f.put("isRowanEasterEggActive", state.rowanEasterEggActive());
        List<String> keys = unlocks.findByUserId(session.getUserId()).stream().map(UserUnlock::getUnlockKey).toList();
        f.put("isEasterEggUnlocked", keys.contains(UserUnlock.EASTER_EGG_NOA));
        f.put("isRowanEasterEggUnlocked", keys.contains(UserUnlock.EASTER_EGG_ROWAN));
        ObjectNode failed = state.pass2Failed();
        f.put("pass2Failed", failed != null);
        if (failed != null) f.put("pass2FailedMessage", failed.path("message").asString(""));
        // true: 스토리 출력 완료, 상태 패스 미시도 (다른 기기에서 진행 중일 수 있음)
        // pass2Failed 와 함께 false: 시도 후 실패, 재시도 또는 건너뛰기 가능
        f.put("pass2Pending", failed != null && failed.path("fresh").asBoolean(false));
        return f;
    }

    /**
     * [10] 게이트를 UI 표시 플래그로 변환 (임계값 판정은 서버가 전담, 브라우저는 임계값을 갖지 않음)
     */
    static ObjectNode gateFlags(GateState g) {
        ObjectNode n = F.objectNode();
        n.put("noaName", GateRules.noaNameUnlocked(g));
        n.put("noaStats", GateRules.noaStatsUnlocked(g));
        n.put("noaTier", GateRules.noaTierUnlocked(g));
        n.put("noaPersonality", GateRules.noaPersonalityUnlocked(g));
        n.put("noaPortrait", GateRules.noaPortraitUnlocked(g));
        n.put("noaJobGear", GateRules.noaJobGearUnlocked(g));
        n.put("noaOrigin", GateRules.noaOriginUnlocked(g));
        n.put("noaFull", GateRules.noaFullUnlocked(g));
        n.put("rowanPromoted", GateRules.rowanPromoted(g));
        n.put("victorDeceased", GateRules.victorDeathKnown(g));
        n.put("echoVisible", GateRules.echoVisible(g));
        n.put("echoRevealed", GateRules.echoRevealed(g));
        return n;
    }

    /**
     * [11] 저장 메시지 1건을 게이트로 가려 JSON 변환
     */
    private ObjectNode message(GameMessage m, GateState gate) {
        ObjectNode n = F.objectNode();
        n.put("seq", m.getSeq());
        n.put("role", m.getRole());
        // 본문 끝의 상태 블록은 구조화해 따로 내려준다 (화면이 문구 형식을 해석하지 않도록).
        // 줄 단위 마스킹 규칙(Noa 능력치 줄 등)이 먼저 적용되도록 전체 본문을 가린 뒤에 분리한다.
        JsonNode storedStatus = m.getStatus() != null ? MAPPER.readTree(m.getStatus()) : null;
        java.util.Set<String> deadNames = new java.util.LinkedHashSet<>();
        if (storedStatus != null) for (String d : StatusBlockParser.deadNamesOf(storedStatus.path("npcs"))) deadNames.add(ClientViewAssembler.text(d, gate));
        var split = StatusBlockParser.split(ClientViewAssembler.text(m.getContent(), gate), deadNames);
        n.put("content", split.narrative());
        if (split.block() != null) n.set("statusBlock", split.block());
        if (m.getThinking() != null) n.put("thinking", ClientViewAssembler.text(m.getThinking(), gate));
        if (m.getStatusThinking() != null) n.put("statusThinking", ClientViewAssembler.text(m.getStatusThinking(), gate));
        if (storedStatus != null) n.set("status", ClientViewAssembler.status(storedStatus, gate));
        // 토큰 사용량은 개발자 도구용: 관리자 계정에게만 내려준다 (요청 인증 정보가 없으면 일반 사용자로 취급)
        if (m.getUsageInfo() != null && requesterIsDeveloper()) n.set("usage", MAPPER.readTree(m.getUsageInfo()));
        n.put("isError", m.isError());
        n.put("timestamp", m.getCreatedAt());
        return n;
    }

    /**
     * [11-1] 현재 요청자가 개발자 도구 사용 계정인지 판정 (인증 정보가 없는 스레드에서는 false)
     */
    private static boolean requesterIsDeveloper() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser user && user.developer();
    }

    /**
     * [12] 메시지에 보관할 상태 스냅샷 생성 (용량이 큰 liveCoreData 와 턴마다 누적되는 목록 제외)
     *
     * 누적 목록(fullNarrativeLog, compressedMemories, allEncounteredNPCs)을 메시지마다 저장하면 용량이 턴 수의 제곱으로 늘어난다.
     * 현재 값은 세션 상태(game_session.state)에만 둔다.
     */
    public static ObjectNode snapshot(JsonNode status) {
        ObjectNode copy = (ObjectNode) status.deepCopy();
        copy.remove("liveCoreData");
        copy.remove("fullNarrativeLog");
        copy.remove("compressedMemories");
        copy.remove("allEncounteredNPCs");
        return copy;
    }
}
