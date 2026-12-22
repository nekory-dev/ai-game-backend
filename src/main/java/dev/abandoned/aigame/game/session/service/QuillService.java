package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.session.logic.GameState;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Quill 구출 이벤트 규칙: Noa의 부탁 허용 조건, 선택 대기 상태, 호감도 999 제한, 만남 처리, 티어 성장.
 *
 * AI 는 장면과 표지만 쓰고, 상태 전이는 서버가 판정한다. 서버가 지시를 넣은 턴의 표지만 인정하며, 선택(수락, 거절)은 서버가 받은 값만 따른다.
 * 호감도 제한은 프롬프트 키 {@link #CAP} 를 통해 상태 병합 단계가 강제한다. 기능 플래그(app.quill.enabled)가 꺼져 있으면 아무 일도 하지 않는다.
 */
@Service
public class QuillService {
    // 영구 마일스톤 (세션 단위)
    public static final String REQUEST = "RESCUE_REQUEST";
    public static final String ACCEPTED = "RESCUE_ACCEPTED";
    public static final String DECLINED = "RESCUE_DECLINED";
    public static final String ENCOUNTERED = "QUILL_ENCOUNTERED";
    public static final String EXEMPT = "RESCUE_EXEMPT";
    public static final String RELEASED = "RESCUE_RELEASED";
    // 프롬프트에만 쓰는 임시 키 (저장하지 않음)
    public static final String CAP = "RESCUE_CAP";
    public static final String D_ASK = "RESCUE_DIRECTIVE_ASK";
    public static final String D_MISSION = "RESCUE_DIRECTIVE_MISSION";
    public static final String D_ACCEPTED = "RESCUE_DIRECTIVE_ACCEPTED";             // Alex이 수락: Noa가 먼저 입을 맞추는 로맨틱한 장면
    public static final String D_ACCEPTED_OTHER = "RESCUE_DIRECTIVE_ACCEPTED_OTHER"; // 그 외 플레이어: 신뢰와 고마움에 눈물 흘리는 장면 (Noa는 Alex만 바라봄)
    public static final String D_DECLINED = "RESCUE_DIRECTIVE_DECLINED";

    public static final int ASK_AFFINITY = 500;
    public static final int EXEMPT_AFFINITY = 1000;
    public static final int ASK_RETRY_LIMIT = 3;
    public static final int ASK_INTERVAL = 5;
    public static final int TIER_MAX = 56;
    public static final int APPEARANCES_PER_TIER = 3;

    private static final Pattern REQUEST_TAG = tag("RESCUE_REQUEST");
    private static final Pattern ENCOUNTERED_TAG = tag("RESCUE_ARRIVED");

    private final GameData data;
    private final AppProperties props;

    public QuillService(GameData data, AppProperties props) {
        this.data = data;
        this.props = props;
    }

    private static Pattern tag(String key) {
        return Pattern.compile("\\[\\s*LOG\\s*:\\s*" + key + "\\s*\\]", Pattern.CASE_INSENSITIVE);
    }

    /** [1] 기능 플래그 */
    public boolean enabled() { return props.getQuill().isEnabled(); }

    private static boolean has(GameState state, String key) { return state.seenMilestones().contains(key); }

    /** 부탁, 수락, 거절, 예외 중 하나라도 결정된 세션인가 (더는 부탁을 하지 않는다) */
    private static boolean decided(GameState state) {
        return has(state, REQUEST) || has(state, ACCEPTED) || has(state, DECLINED) || has(state, EXEMPT);
    }

    /** 호감도 999 제한 대상인가 (수락, 예외, AI 실패로 인한 해제가 없을 때) */
    private boolean capped(GameState state) {
        return enabled() && !has(state, ACCEPTED) && !has(state, EXEMPT) && !has(state, RELEASED);
    }

    /** 상태의 관계 목록에서 Noa 호감도 (없으면 0) */
    private static double noaAffinity(GameState state) {
        for (JsonNode r : state.status().path("relationships")) {
            if ("noa".equals(r.path("targetId").asString(""))) return r.path("affinity").asDouble(0);
        }
        return 0;
    }

    /**
     * [2] 일반 턴 시작 전 준비: 기능이 켜진 뒤 처음 보는 세션이 이미 Noa 호감도 1000 이상이면 제한 예외를 기록한다.
     */
    public void prepare(GameState state) {
        if (enabled() && !decided(state) && noaAffinity(state) >= EXEMPT_AFFINITY) state.addMilestones(List.of(EXEMPT));
    }

    /**
     * [3] 일반 턴에 주입할 지시 키 산출
     *
     * 부탁 허용 조건: 호감도 500 이상, 이름 공개됨, Rowan 이스터에그 중 아님, 아직 결정 전, 선택 대기 중 아님.
     * 표지를 못 받으면 처음 3회는 매 턴, 이후에는 5턴에 한 번 다시 지시한다. 수락한 뒤 만나기 전에는 임무 지시를 넣는다.
     *
     * @param turnNo 이번 턴 번호 (세션의 현재 턴 수)
     */
    public List<String> directives(GameState state, int turnNo) {
        if (!enabled() || state.quillPending()) return List.of();
        if (has(state, ACCEPTED) && !has(state, ENCOUNTERED)) return List.of(D_MISSION);
        boolean eligible = !decided(state) && noaAffinity(state) >= ASK_AFFINITY && has(state, "NOA_NAME_REVEALED") && !state.rowanEasterEggActive();
        if (!eligible) return List.of();
        boolean due = state.quillInt("quillAskFails") < ASK_RETRY_LIMIT || turnNo - state.quillInt("quillLastAsk") >= ASK_INTERVAL;
        return due ? List.of(D_ASK) : List.of();
    }

    /**
     * [4] 프롬프트 요청에 붙일 임시 키 (저장된 마일스톤에 더해 모델 요청 본문에만 쓴다)
     */
    public List<String> promptKeys(GameState state) {
        List<String> keys = new ArrayList<>(state.quillDirectives());
        if (capped(state)) keys.add(CAP);
        return keys;
    }

    /**
     * [5] 서사 결과 처리: 지시를 넣은 턴의 표지만 인정해 상태를 전이한다
     *
     * 부탁 표지 -> 선택 대기, 표지 없음 -> 실패 횟수 증가 (3회 실패하면 호감도 제한 해제), 만남 표지 -> Quill를 핵심 데이터에 합침.
     */
    public void afterNarrative(GameState state, String narrative, int turnNo) {
        List<String> sent = state.quillDirectives();
        if (sent.isEmpty()) return;
        String text = narrative == null ? "" : narrative;
        if (sent.contains(D_ASK)) {
            if (REQUEST_TAG.matcher(text).find()) {
                state.addMilestones(List.of(REQUEST));
                state.quillPending(true);
                state.quillInt("quillAskFails", 0);
            } else {
                int fails = state.quillInt("quillAskFails") + 1;
                state.quillInt("quillAskFails", fails);
                state.quillInt("quillLastAsk", turnNo);
                if (fails >= ASK_RETRY_LIMIT && !has(state, RELEASED)) state.addMilestones(List.of(RELEASED));
            }
        }
        if (sent.contains(D_MISSION) && ENCOUNTERED_TAG.matcher(text).find()) {
            state.addMilestones(List.of(ENCOUNTERED));
        }
        state.quillDirectives(List.of());
    }

    /** 만남이 확정된 세션의 핵심 데이터에 미공개 인물의 코어 항목이 없으면 합친다 (상태 병합이 핵심 데이터를 갱신한 뒤에 호출) */
    private void ensureCoreEntry(GameState state) {
        ArrayNode core = state.coreData();
        for (ObjectNode entry : data.forLanguage(state.language()).hiddenCoreData()) {
            boolean exists = false;
            for (JsonNode c : core) if (entry.path("id").asString().equals(c.path("id").asString(""))) { exists = true; break; }
            if (!exists) core.add(entry.deepCopy());
        }
    }

    /**
     * [6] 선택 적용: 마일스톤 기록, 선택 대기 해제, 거절이면 Noa 호감도 0, 이후 장면 지시 키 저장
     *
     * 결정은 장면 턴이 실패해도 유지되도록 호출하는 쪽이 먼저 저장한다.
     */
    public void applyChoice(GameState state, boolean accept) {
        state.quillPending(false);
        state.addMilestones(List.of(accept ? ACCEPTED : DECLINED));
        if (!accept) {
            for (JsonNode r : state.status().path("relationships")) {
                if ("noa".equals(r.path("targetId").asString("")) && r instanceof ObjectNode o) o.put("affinity", 0);
            }
        }
        boolean alex = CharacterNames.isAlex(state.playerName());
        state.quillDirectives(List.of(!accept ? D_DECLINED : alex ? D_ACCEPTED : D_ACCEPTED_OTHER));
    }

    /**
     * [7] 티어 성장: Quill가 등장인물 목록에 있는 턴마다 횟수 1 증가 (한 턴 1회), 티어 = min(56, 1 + 횟수 / 3)
     *
     * 상태의 등장인물, 만난 인물 목록과 세션의 핵심 데이터에 같은 값을 쓴다.
     */
    public void growTier(GameState state, ObjectNode newStatus) {
        if (!has(state, ENCOUNTERED)) return;
        ensureCoreEntry(state);
        boolean present = false;
        for (JsonNode n : newStatus.path("npcs")) if ("quill".equals(n.path("id").asString(""))) { present = true; break; }
        int count = state.quillInt("quillAppearances") + (present ? 1 : 0);
        state.quillInt("quillAppearances", count);
        String tier = String.valueOf(Math.min(TIER_MAX, 1 + count / APPEARANCES_PER_TIER));
        for (String field : List.of("npcs", "allEncounteredNPCs")) {
            for (JsonNode n : newStatus.path(field)) if ("quill".equals(n.path("id").asString("")) && n instanceof ObjectNode o) o.put("tier", tier);
        }
        for (JsonNode c : state.coreData()) if ("quill".equals(c.path("id").asString("")) && c instanceof ObjectNode o) o.put("tier", tier);
    }
}
