package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.budget.BudgetGuard;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.userkey.KeyRoute;
import dev.abandoned.aigame.userkey.UserKeyService;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.StoryTexts;
import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.logic.TurnLogic;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.game.session.support.SessionGuard;
import dev.abandoned.aigame.gemini.service.GeminiService;
import dev.abandoned.aigame.view.ClientViewAssembler;
import dev.abandoned.aigame.view.GateState;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** NPC 관리: 코어 DB 승격, 커스텀 캐릭터 추가, 조연 삭제. TS hooks/useNPCManager.ts 이식. 세션당 단독 실행은 SessionGuard 로 보장. */
@Service
public class NpcService {
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final Collator KOREAN = Collator.getInstance(Locale.KOREAN);

    private static final List<String> POSITIVE = List.of("친구", "동료", "아군", "신뢰", "연인", "호감", "좋아함", "동경", "은인", "파트너", "소중한", "가족",
            "조력자", "스승", "제자", "사랑", "호의", "추종", "심복", "주인", "충성", "빚졌", "구해줬");
    private static final List<String> NEGATIVE = List.of("적", "원수", "증오", "싫어함", "경쟁", "라이벌", "경계", "대립", "혐오", "쓰레기", "배신자",
            "타깃", "원한", "악연", "불신", "혐오", "죽이려", "숙적", "피로 씻어야");

    /** 영어 관계 서술문의 호감도 키워드 (단어 단위, 대소문자 무시). 한국어 키워드와 같은 구간으로 나눈다. */
    private static final java.util.regex.Pattern EN_NEGATIVE = wordPattern("enem(?:y|ies)", "foes?", "hat(?:e|es|ed|red|ing)", "despis\\w*", "loath\\w*", "rivals?", "rivalry", "distrust\\w*", "wary",
            "hostil\\w*", "betray\\w*", "traitors?", "scum", "trash", "grudges?", "resent\\w*", "nemesis", "vendetta", "targets?", "tries to kill", "out to kill");
    private static final java.util.regex.Pattern EN_VERY_NEGATIVE = wordPattern("nemesis", "sworn enem(?:y|ies)", "arch-?enem(?:y|ies)", "vendetta", "avenged?", "blood feud", "tries to kill", "out to kill");
    private static final java.util.regex.Pattern EN_POSITIVE = wordPattern("friends?", "friendly", "friendship", "all(?:y|ies)", "comrades?", "partners?", "trust\\w*", "lovers?", "loved?", "likes?", "fond\\w*",
            "admir\\w*", "adore\\w*", "savior", "benefactor", "precious", "cherish\\w*", "famil(?:y|ial)", "helpers?", "mentors?", "disciples?", "apprentices?", "goodwill", "follower",
            "devot\\w*", "confidant", "master", "loyal\\w*");
    private static final java.util.regex.Pattern EN_DEEP = wordPattern("lovers?", "loved?", "beloved", "precious", "famil(?:y|ial)", "soulmate");
    private static final java.util.regex.Pattern EN_DEBT = wordPattern("savior", "benefactor", "saved", "owes?");

    private static java.util.regex.Pattern wordPattern(String... words) {
        return java.util.regex.Pattern.compile("\\b(?:" + String.join("|", words) + ")\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
    }

    /**
     * [0] 승급한 인물의 관계 서술문에서 시작 호감도 추정 (게임 언어의 키워드)
     *
     * 부정 키워드가 있으면 -300 (원수 계열은 -800), 긍정 키워드가 있으면 300 (연인, 가족 계열 800, 은인 계열 500). 일본어는 부분 문자열 키워드.
     */
    static int startingAffinity(String relation, String lang) {
        if ("ko".equals(lang) || lang == null) {
            boolean negative = NEGATIVE.stream().anyMatch(relation::contains);
            boolean positive = POSITIVE.stream().anyMatch(relation::contains);
            if (negative) return relation.contains("원수") || relation.contains("죽이려") || relation.contains("숙적") ? -800 : -300;
            if (!positive) return 0;
            if (relation.contains("연인") || relation.contains("사랑") || relation.contains("소중한") || relation.contains("가족")) return 800;
            return relation.contains("은인") || relation.contains("빚졌") || relation.contains("구해줬") ? 500 : 300;
        }
        if ("ja".equals(lang)) return dev.abandoned.aigame.game.session.logic.RelationKeywordsJa.affinity(relation, false);
        if (EN_NEGATIVE.matcher(relation).find()) return EN_VERY_NEGATIVE.matcher(relation).find() ? -800 : -300;
        if (!EN_POSITIVE.matcher(relation).find()) return 0;
        if (EN_DEEP.matcher(relation).find()) return 800;
        return EN_DEBT.matcher(relation).find() ? 500 : 300;
    }

    private final GameData data;
    private final GeminiService gemini;
    private final GameSessionService sessionService;
    private final GameSessionRepository sessions;
    private final GameMessageRepository messages;
    private final ClientViewService views;
    private final SessionGuard guard;
    private final BudgetGuard budget;
    private final TransactionTemplate tx;
    private final UserKeyService userKeys;

    private final StoryTexts story;

    public NpcService(GameData data, GeminiService gemini, GameSessionService sessionService, GameSessionRepository sessions,
                      GameMessageRepository messages, ClientViewService views, SessionGuard guard, BudgetGuard budget, TransactionTemplate tx,
                      UserKeyService userKeys, StoryTexts story) {
        this.story = story;
        this.data = data;
        this.gemini = gemini;
        this.sessionService = sessionService;
        this.sessions = sessions;
        this.messages = messages;
        this.views = views;
        this.guard = guard;
        this.budget = budget;
        this.tx = tx;
        this.userKeys = userKeys;
    }

    /**
     * [1] 스토리 등장 인물의 코어 DB 승격
     *
     * AI 가 코어 항목을 생성하고, 이미 있으면 갱신. 결과 안내 메시지를 로그에 추가.
     *
     * @param npcName 승격 대상 이름 (1~80자)
     * @throws ApiException 이름 길이 위반 시 400, 슬롯 저장본 또는 동기화 실패 상태면 409
     */
    public ObjectNode promote(long userId, String sessionId, String npcName) {
        if (npcName == null || npcName.isBlank() || npcName.length() > 80) throw new ApiException(HttpStatus.BAD_REQUEST, "npcName: Expected 1-80 characters");
        KeyRoute route = budget.check(userId);   // 코어 항목 생성은 모델 호출이므로 한도 적용
        return userKeys.runAs(userId, route, () -> guard.run(sessionId, () -> {
            GameSession session = playable(userId, sessionId);
            GameState state = GameState.parse(session.getState());
            ObjectNode entry = gemini.promoteNPCToCore(F.stringNode(npcName), state.profile(), state.status(), state.coreData(), state.language());
            splitEnglishName(entry, state, null);   // 이름은 한글만 두고 괄호 영문은 보조 표기용 목록으로

            boolean updating = indexOfId(state.coreData(), entry.path("id").asString("")) != -1;
            upsertCore(state, entry);
            putNpc(state, entry, entry.path("age").asString(""), true);

            String name = entry.path("name").asString("");
            String text = updating
                    ? "[ SYSTEM ALERT: CORE DB BACKGROUND UPDATED ]\n[ ID: " + name + " ]\n" + story.get(state.language(), "story.npc_core_updated")
                    : "[ SYSTEM ALERT: ENTITY PROMOTED TO CORE DB ]\n[ ID: " + name + " ]\n" + story.get(state.language(), "story.npc_promoted");
            return finish(session, state, text);
        }));
    }

    private static final java.util.regex.Pattern NAME_WITH_ENGLISH = java.util.regex.Pattern.compile("^(.+?)\\s*\\(([A-Za-z][A-Za-z '-]{0,31})\\)\\s*$");
    private static final java.util.regex.Pattern LEADING_NUMBER = java.util.regex.Pattern.compile("^\\d+");
    private static final java.util.regex.Pattern ANY_PARENS = java.util.regex.Pattern.compile("\\s*\\([^)]*\\)");

    /**
     * 인물 항목의 이름을 한글만으로 정리하고 영문 이름은 세션의 별도 목록에 둔다
     *
     * AI 가 이름 뒤에 `(Newbie)` 처럼 영문을 붙여 오는 경우를 분리한다. 입력 화면에서 영문 이름을 직접 받았으면 그 값을 우선한다.
     *
     * @param typedEnglish 입력 화면에서 받은 영문 이름 (없으면 빈 문자열 또는 null)
     */
    private static void splitEnglishName(ObjectNode entry, GameState state, String typedEnglish) {
        String raw = entry.path("name").asString("");
        java.util.regex.Matcher m = NAME_WITH_ENGLISH.matcher(raw);
        String korean = m.matches() ? m.group(1).strip() : ANY_PARENS.matcher(raw).replaceAll("").strip();
        if (korean.isEmpty()) return;
        entry.put("name", korean);
        java.util.regex.Matcher tier = LEADING_NUMBER.matcher(entry.path("tier").asString(""));
        if (tier.find()) entry.put("tier", tier.group());   // 티어는 숫자만 (설명은 직업 칸에 있음)
        String english = typedEnglish != null && !typedEnglish.isBlank() ? typedEnglish : m.matches() ? m.group(2) : null;
        state.putEnglishName(korean, english);
    }

    /**
     * [2] 플레이어 커스텀 캐릭터 추가
     *
     * AI 가 캐릭터 시트를 작성. 초기 호감도는 관계 문구의 긍정/부정 키워드로 추정
     * (플레이어 언급 시에만: 부정 -300, 원수 계열 -800, 긍정 300, 은인 계열 500, 연인 계열 800).
     *
     * @param rawProfile 클라이언트가 보낸 원본 프로필 (cleanProfile 로 정제)
     */
    public ObjectNode addCustom(long userId, String sessionId, JsonNode rawProfile) {
        ObjectNode profile = GameSessionService.cleanProfile(rawProfile);
        KeyRoute route = budget.check(userId);   // 캐릭터 시트 생성은 모델 호출이므로 한도 적용
        return userKeys.runAs(userId, route, () -> guard.run(sessionId, () -> {
            GameSession session = playable(userId, sessionId);
            GameState state = GameState.parse(session.getState());
            profile.put("gender", dev.abandoned.aigame.game.session.logic.GenderText.localize(profile.path("gender").asString(""), state.language()));   // 선택값(한국어)을 게임 언어 표기로
            ObjectNode entry = gemini.analyzeCustomCharacter(profile, state.profile(), state.coreData(), state.language());
            splitEnglishName(entry, state, profile.path("englishName").asString(""));

            if (indexOfId(state.coreData(), entry.path("id").asString("")) == -1) state.coreData().add(entry);

            String relation = entry.path("relation").asString("");
            int affinity = 0;
            if (relation.contains(state.playerName()) || relation.contains(CharacterNames.playerLabel(state.language()))) {
                affinity = startingAffinity(relation, state.language());
            }

            String id = entry.path("id").asString("");
            String shortName = entry.path("name").asString("").split(" \\(", -1)[0];
            ObjectNode rel = F.objectNode();
            rel.put("targetId", id);
            rel.put("targetName", shortName);
            rel.put("affinity", affinity);
            ArrayNode rels = state.status().path("relationships").isArray() ? (ArrayNode) state.status().get("relationships") : F.arrayNode();
            int existing = -1;
            for (int i = 0; i < rels.size(); i++) if (id.equals(rels.get(i).path("targetId").asString(null))) { existing = i; break; }
            if (existing != -1) rels.set(existing, rel); else rels.add(rel);
            state.status().set("relationships", rels);

            putNpc(state, entry, entry.path("age").asString(""), false);
            return finish(session, state,
                    "[ SYSTEM ALERT: NEW ENTITY REGISTERED ]\n[ ID: " + entry.path("name").asString("") + " ]\n" + story.get(state.language(), "story.npc_registered"));
        }));
    }

    /**
     * [3] 조연 삭제 (NPC 목록, 기억, 관계, 코어 데이터에서 제거)
     *
     * 코어 캐릭터, 플레이어, 커스텀 캐릭터, Rowan 모드 중 Noa는 삭제 불가.
     *
     * @param npcName 삭제 대상 이름 (1~80자)
     * @throws ApiException 이름 길이 위반 시 400, 삭제 불가 인물이면 409
     */
    public ObjectNode forget(long userId, String sessionId, String npcName) {
        if (npcName == null || npcName.isBlank() || npcName.length() > 80) throw new ApiException(HttpStatus.BAD_REQUEST, "name: Expected 1-80 characters");
        return guard.run(sessionId, () -> {
            GameSession session = playable(userId, sessionId);
            GameState state = GameState.parse(session.getState());
            GateState gateBefore = ClientViewService.gate(session, state);
            String norm = TurnLogic.normalizeName(npcName);

            boolean core = data.forLanguage(state.language()).coreLoreData().stream().anyMatch(c -> TurnLogic.normalizeName(c.path("name").asString("")).equals(norm));
            boolean player = norm.equals(TurnLogic.normalizeName(state.playerName()));
            boolean custom = false;
            for (JsonNode c : state.coreData()) {
                if (c.path("id").asString("").startsWith("custom_") && TurnLogic.normalizeName(c.path("name").asString("")).equals(norm)) custom = true;
            }
            boolean noa = CharacterNames.is(norm, "noa");
            if ((state.rowanEasterEggActive() && noa) || core || player || custom) {
                throw ApiException.of(HttpStatus.CONFLICT, "error.npc_cannot_delete");
            }

            ObjectNode status = state.status();
            if (status.path("npcMemory").isObject()) {   // 정규화한 이름이 같은 키(괄호, 띄어쓰기 변형)도 함께 삭제
                ObjectNode memory = (ObjectNode) status.get("npcMemory");
                List<String> sameNpc = new ArrayList<>();
                for (String key : memory.propertyNames()) if (key.equals(npcName) || TurnLogic.normalizeName(key).equals(norm)) sameNpc.add(key);
                sameNpc.forEach(memory::remove);
            }
            status.set("npcs", without(status.path("npcs"), "name", norm));
            status.set("allEncounteredNPCs", without(status.path("allEncounteredNPCs"), "name", norm));
            status.set("relationships", without(status.path("relationships"), "targetName", norm));
            String fallbackId = "custom_fallback_" + npcName;
            status.set("liveCoreData", withoutId(status.path("liveCoreData"), fallbackId));
            state.coreData(withoutId(state.coreData(), fallbackId));

            save(session, state, List.of());
            return views.delta(session, state, List.of(), ClientViewService.gateDiffers(gateBefore, ClientViewService.gate(session, state)));
        });
    }

    /**
     * [4] 수정 가능한 세션 로드
     *
     * @throws ApiException 저장 슬롯이거나 pass2 동기화 실패 상태면 409
     */
    private GameSession playable(long userId, String sessionId) {
        GameSession session = sessionService.load(userId, sessionId);
        if (session.getSlot() != null) throw ApiException.of(HttpStatus.CONFLICT, "error.slot_not_editable");
        if (GameState.parse(session.getState()).pass2Failed() != null) {
            throw ApiException.of(HttpStatus.CONFLICT, "error.status_sync_required");
        }
        return session;
    }

    /**
     * [5] 코어 데이터에 id 기준 추가 또는 교체
     */
    private static void upsertCore(GameState state, ObjectNode entry) {
        int i = indexOfId(state.coreData(), entry.path("id").asString(""));
        if (i == -1) state.coreData().add(entry); else state.coreData().set(i, entry);
    }

    /**
     * [6] 등장 NPC 목록에 캐릭터 등록
     *
     * 같은 이름은 교체. 정렬은 플레이어, 코어 및 커스텀, 나머지 순이고 같은 그룹은 가나다순.
     *
     * @param fullName true 면 괄호 포함 전체 이름, false 면 괄호 앞 이름만 사용
     */
    private void putNpc(GameState state, ObjectNode entry, String age, boolean fullName) {
        ObjectNode npc = F.objectNode();
        npc.put("name", fullName ? entry.path("name").asString("") : entry.path("name").asString("").split(" \\(", -1)[0]);
        npc.put("age", age);
        npc.put("gender", entry.path("gender").asString(""));
        npc.put("tier", entry.path("tier").asString("").split(" ", -1)[0]);
        npc.put("specialty", entry.path("job").asString(""));
        npc.put("status", story.get(state.language(), "status.unknown"));
        npc.put("action", story.get(state.language(), "status.idle"));
        npc.put("id", entry.path("id").asString(""));

        String newNorm = TurnLogic.normalizeName(npc.path("name").asString(""));
        List<JsonNode> list = new ArrayList<>();
        for (JsonNode n : state.status().path("npcs")) if (!TurnLogic.normalizeName(n.path("name").asString("")).equals(newNorm)) list.add(n);
        list.add(npc);

        String player = TurnLogic.normalizeName(state.playerName());
        List<String> coreIds = data.forLanguage(state.language()).coreLoreData().stream().map(c -> c.path("id").asString("")).toList();
        list.sort((a, b) -> {
            String na = TurnLogic.normalizeName(a.path("name").asString(""));
            String nb = TurnLogic.normalizeName(b.path("name").asString(""));
            boolean coreA = coreIds.contains(java.util.Objects.requireNonNullElse(CharacterNames.idOf(na), "")) || a.path("id").asString("").startsWith("custom_");
            boolean coreB = coreIds.contains(java.util.Objects.requireNonNullElse(CharacterNames.idOf(nb), "")) || b.path("id").asString("").startsWith("custom_");
            if (na.equals(player)) return -1;
            if (nb.equals(player)) return 1;
            if (coreA && !coreB) return -1;
            if (!coreA && coreB) return 1;
            return KOREAN.compare(a.path("name").asString(""), b.path("name").asString(""));
        });
        ArrayNode out = F.arrayNode();
        list.forEach(out::add);
        state.status().set("npcs", out);
    }

    /**
     * [7] 안내 메시지 저장 및 델타 뷰 반환
     *
     * 메시지 seq 는 기존 마지막 seq 다음 번호.
     */
    private ObjectNode finish(GameSession session, GameState state, String notice) {
        List<GameMessage> stored = messages.findAllOf(session.getId());
        int seq = stored.isEmpty() ? 0 : stored.get(stored.size() - 1).getSeq() + 1;
        GameMessage note = new GameMessage(session.getId(), seq, "model", notice).status(ClientViewService.snapshot(state.status()).toString())
                .gate(ClientViewService.gate(session, state).snapshot());
        save(session, state, List.of(note));
        return views.delta(session, state, List.of(note), false);
    }

    /**
     * [8] 세션과 메시지를 한 트랜잭션으로 저장
     *
     * @throws ApiException 낙관적 락 충돌(다른 곳에서 먼저 진행) 시 409
     */
    private void save(GameSession session, GameState state, List<GameMessage> toSave) {
        session.update(state.toJson(), session.getTurnNo());
        try {
            tx.executeWithoutResult(s -> {
                toSave.forEach(messages::save);
                sessions.save(session);
            });
        } catch (OptimisticLockingFailureException e) {
            throw ApiException.of(HttpStatus.CONFLICT, "error.game_advanced_elsewhere");
        }
    }

    /**
     * [9] 코어 배열에서 id 위치 탐색
     *
     * @return 없으면 -1
     */
    private static int indexOfId(ArrayNode core, String id) {
        for (int i = 0; i < core.size(); i++) if (id.equals(core.get(i).path("id").asString(null))) return i;
        return -1;
    }

    /**
     * [10] 정규화한 이름이 다른 항목만 남긴 새 배열 반환
     */
    private static ArrayNode without(JsonNode list, String nameField, String normalizedName) {
        ArrayNode out = F.arrayNode();
        if (list != null && list.isArray()) {
            for (JsonNode n : list) if (!TurnLogic.normalizeName(n.path(nameField).asString("")).equals(normalizedName)) out.add(n);
        }
        return out;
    }

    /**
     * [11] id 가 다른 항목만 남긴 새 배열 반환
     */
    private static ArrayNode withoutId(JsonNode list, String id) {
        ArrayNode out = F.arrayNode();
        if (list != null && list.isArray()) for (JsonNode n : list) if (!id.equals(n.path("id").asString(null))) out.add(n);
        return out;
    }
}
