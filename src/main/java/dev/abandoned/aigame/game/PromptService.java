package dev.abandoned.aigame.game;

import dev.abandoned.aigame.game.js.Js;
import dev.abandoned.aigame.game.js.JsTypeError;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Gemini 프롬프트 4종 생성. 원본 constants.ts 의 STATIC_NARRATIVE_PROMPT, DYNAMIC_NARRATIVE_PROMPT,
 * STATUS_SYSTEM_PROMPT, STATUS_CONTEXT_PROMPT 1:1 이식. 출력은 문자 단위로 동일해야 한다 (골든 테스트 기준).
 * 문구는 resources/prompts 폴더의 txt 파일에 있다. 수정 시 토큰 자리표시자와 공백을 그대로 유지할 것.
 *
 * <p>입력은 클라이언트가 보낸 임의 JSON 이라 JsonNode 로 받는다. 없는 필드는 원본 템플릿 리터럴처럼 undefined 로 출력.
 */
@Component
public class PromptService {

    private final GameData data;
    private final PromptTemplates tpl = new PromptTemplates();
    /**
     * true 면 턴마다 바뀌지 않는 고정 규칙(주인공 절대 규칙, 호감도 연기 규칙표)을 캐시되는 정적 지침 끝으로 옮기고
     * 동적 프롬프트에서는 뺀다 (입력 토큰 비용 절감). false 는 원본 구성 (골든 테스트 기준).
     * 옮기는 문구는 캐시 키(이름, 모드, 마일스톤)에 이미 포함된 값에만 의존한다.
     */
    private final boolean fixedRulesInCache;

    /** [0] 서사 입력 끝에 붙이는 응답 언어 리마인더 (기본 언어는 빈 문자열) */
    public String languageReminder() {
        return PromptLanguage.directive("response-language-reminder");
    }

    /** 원본 구성 (고정 규칙이 동적 프롬프트에 있음) */
    public PromptService(GameData data) {
        this(data, false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PromptService(GameData data, @org.springframework.beans.factory.annotation.Value("${app.prompt.fixed-rules-in-cache:true}") boolean fixedRulesInCache) {
        this.data = data;
        this.fixedRulesInCache = fixedRulesInCache;
    }

    /** [0-1] 지금 게임 언어의 데이터 묶음 (언어 범위 밖이거나 한국어면 원본) */
    private GameData data() {
        return data.forLanguage(PromptLanguage.current());
    }

    // ===================================================================================== 1패스: 시스템 프롬프트

    /**
     * [1] 1패스 시스템 프롬프트 생성
     *
     * <p>Gemini 캐시 대상.
     *
     * <p>프로필 이름이 Alex일 때만 Echo 관련 블록 포함. Echo 노출 단계는 seenMilestones 로 결정.
     * 모드 지시문은 Rowan가 Noa보다 우선.
     */
    public String staticNarrativePrompt(JsonNode profile, Boolean easter, Boolean rowan, List<String> seenMilestones) {
        List<String> seen = seenMilestones == null ? List.of() : seenMilestones;
        JsonNode nameNode = Js.get(profile, "name");
        boolean isAlex = CharacterNames.isAlex(nameNode);
        String name = Js.str(nameNode);

        List<String> legacy = new ArrayList<>();
        for (JsonNode c : data().legacyLoreData().get("characters")) {
            legacy.add(tpl.render("static-legacy-char", Map.of(
                    "char.name", Js.str(Js.get(c, "name")),
                    "char.status", Js.str(Js.get(c, "status")),
                    "char.tier", Js.str(Js.get(c, "tier")),
                    "char.background", Js.str(Js.get(c, "background")))));
        }
        String legacyCharactersText = String.join("\n", legacy);

        boolean isEchoDiscovered = seen.contains("ECHO_ENCOUNTERED") || seen.contains("ECHO_REVEALED");
        boolean isEchoRevealed = seen.contains("ECHO_REVEALED");

        List<String> extra = new ArrayList<>();
        for (ObjectNode npc : data().extraNpcData()) {
            boolean isEcho = "echo".equals(Js.get(npc, "id").asString());
            if (isEcho && !isAlex) continue;
            Map<String, String> v = Map.of(
                    "npc.name", Js.str(Js.get(npc, "name")),
                    "npc.tier", Js.str(Js.get(npc, "tier")),
                    "npc.job", Js.str(Js.get(npc, "job")),
                    "npc.background", Js.str(Js.get(npc, "background")));
            extra.add(isEcho && !isEchoDiscovered ? tpl.render("static-extra-npc-echo-hidden", v) : tpl.render("static-extra-npc", v));
        }
        String extraNpcsText = String.join("\n", extra);

        String echoLoreInstruction = "";
        if (isAlex) {
            String variant = !isEchoDiscovered
                    ? tpl.render("static-echo-lore-hidden", Map.of("profile.name", name))
                    : !isEchoRevealed ? tpl.raw("static-echo-lore-encountered") : tpl.raw("static-echo-lore-revealed");
            echoLoreInstruction = tpl.raw("static-echo-lore-head") + variant;
        }

        String modeInstruction = Js.truthy(rowan) ? tpl.render("static-mode-rowan", Map.of("profile.name", name))
                : Js.truthy(easter) ? tpl.render("static-mode-noa", Map.of("profile.name", name)) : "";

        Map<String, String> nameOnly = Map.of("profile.name", name);
        String rowanGate = tpl.render(!seen.contains("ROWAN_LOVER_DECEASED") ? "static-rowan-gate-open" : "static-rowan-gate-deceased", nameOnly);
        String noaGate = tpl.render(!seen.contains("NOA_NAME_REVEALED") ? "static-noa-gate-hidden" : "static-noa-gate-revealed", nameOnly);
        String alexBlock = "";
        if (isAlex) {
            String echoGate = tpl.render(!seen.contains("ECHO_REVEALED") ? "static-echo-gate-open" : "static-echo-gate-revealed", nameOnly);
            alexBlock = "\n" + echoGate + tpl.raw("static-fam-members");
        }

        Map<String, String> v1 = Map.of("modeInstruction", modeInstruction, "profile.name", name);
        Map<String, String> v3 = Map.of(
                "worldInfo", Js.str(Js.get(data().legacyLoreData().get("worldInfo"), "content")),
                "orphanage", Js.str(Js.get(data().orphanageLore(), "content")),
                "fam", Js.str(Js.get(data().famLore(), "content")),
                "cpManual", Js.str(Js.get(data().cpSystemManualLore(), "content")),
                "legacyCharactersText", legacyCharactersText,
                "extraNpcsText", extraNpcsText,
                "echoLoreInstruction", echoLoreInstruction);

        String fixedRules = fixedRulesInCache ? tpl.render("static-fixed-rules", fixedRuleBlocks(name)) : "";
        return tpl.render("static-1", v1) + rowanGate + "\n" + noaGate + "\n" + alexBlock + tpl.render("static-3", v3) + fixedRules
                + PromptLanguage.directive("response-language");
    }

    /**
     * [1-1] 턴마다 바뀌지 않는 고정 규칙 블록 (주인공 절대 규칙, 호감도 연기 규칙표)
     *
     * 원본 구성에서는 동적 프롬프트 안에, 캐시 구성에서는 정적 지침 끝에 들어가며 문구는 한 곳(dynamic-rules.txt, dynamic-affinity.txt)에만 둔다.
     */
    private Map<String, String> fixedRuleBlocks(String name) {
        return Map.of("rulesBlock", tpl.render("dynamic-rules", Map.of("profile.name", name)), "affinityBlock", tpl.raw("dynamic-affinity"));
    }

    // ===================================================================================== 1패스: 턴별 프롬프트

    /**
     * [2] 1패스 턴별 프롬프트 생성 (설정, 관계, 현재 상태 포함)
     *
     * <p>구성: 설정, 캐릭터, 서사 로그, 현재 상태.
     *
     * <p>원본 JS 의 TypeError 시점을 그대로 재현한다 (JsTypeError 발생 조건 변경 금지).
     *
     * @throws JsTypeError profile.name 이 문자열이 아니거나 relationships, coreData, 로그 목록이 배열이 아닐 때 발생
     */
    public String dynamicNarrativePrompt(JsonNode profile, JsonNode coreData, JsonNode relationships, JsonNode tierOverrides,
                                         JsonNode currentStatus, Boolean easter, Boolean rowan, List<String> seenMilestones) {
        List<String> seen = seenMilestones == null ? List.of() : seenMilestones;
        JsonNode nameNode = Js.get(profile, "name");
        Js.requireString(nameNode, "profile.name"); // 원본이 profile.name.trim() 을 호출하므로 문자열 필수
        boolean isAlex = CharacterNames.isAlex(nameNode);
        String name = Js.str(nameNode);
        // relationships 미정의 시 빈 배열 취급, 원본이 find() 로 순회하므로 배열 아니면 실패
        if (!Js.isUndefined(relationships)) {
            if (!relationships.isArray()) throw new JsTypeError("relationships.find is not a function");
            for (JsonNode r : relationships) Js.get(r, "targetId");
        }

        Map<String, String> nameOnly = Map.of("profile.name", name);
        String noaNameRevealInstruction = !seen.contains("NOA_NAME_REVEALED")
                ? tpl.raw("dynamic-noa-hidden") : tpl.raw("dynamic-noa-revealed");
        noaNameRevealInstruction += quillInstructions(seen);   // Quill 이벤트 키가 있을 때만 덧붙음 (없으면 기존 출력과 동일)

        boolean isEchoDiscovered = seen.contains("ECHO_ENCOUNTERED") || seen.contains("ECHO_REVEALED");
        boolean isEchoRevealed = seen.contains("ECHO_REVEALED");

        List<ObjectNode> npcSource = new ArrayList<>(data().extraNpcData());
        if (seen.contains("QUILL_ENCOUNTERED")) npcSource.addAll(data().hiddenNpcData());   // 만난 뒤에만 미공개 인물을 외부 인물로 취급
        List<String> extra = new ArrayList<>();
        for (ObjectNode npc : npcSource) {
            boolean isEcho = "echo".equals(Js.get(npc, "id").asString());
            if (isEcho && !isAlex) continue;
            Map<String, String> v = new LinkedHashMap<>();
            v.put("npc.name", Js.str(Js.get(npc, "name")));
            v.put("npc.tier", Js.str(Js.get(npc, "tier")));
            v.put("npc.job", Js.str(Js.get(npc, "job")));
            v.put("npc.appearance", visibleAppearance(Js.get(npc, "id").asString(), Js.str(Js.get(npc, "appearance")), isEchoDiscovered));
            v.put("npc.cyberware", Js.str(Js.get(npc, "cyberware")));
            v.put("npc.look", lookLine(visibleLook(Js.get(npc, "id").asString(), isEchoDiscovered, isEchoRevealed)) + ageNoteLine(Js.get(npc, "id").asString()));
            v.put("background", (isEcho && !isEchoRevealed)
                    ? data().echoErasedRecord() : Js.str(Js.get(npc, "background")));
            extra.add(isEcho && !isEchoDiscovered ? tpl.render("dynamic-extra-npc-echo-hidden", v) : tpl.render("dynamic-extra-npc", v));
        }
        String extraNpcsText = String.join("\n", extra);

        String echoLoreInstruction = "";
        if (isAlex) {
            echoLoreInstruction = isEchoRevealed ? tpl.render("dynamic-echo-unlocked", nameOnly)
                    : !isEchoDiscovered ? tpl.render("dynamic-echo-locked", nameOnly) : tpl.raw("dynamic-echo-encountered");
        }

        if (Js.isNullish(coreData) || !coreData.isArray()) throw new JsTypeError("coreData.map is not a function");
        List<String> chars = new ArrayList<>();
        for (JsonNode c : coreData) {
            Map<String, String> v = new LinkedHashMap<>();
            for (String f : List.of("name", "id", "title", "age", "gender", "tier", "origin", "job", "appearance", "gear", "personality", "background", "relation")) {
                v.put("char." + f, Js.str(Js.get(c, f)));
            }
            v.put("char.appearance", visibleAppearance(Js.str(Js.get(c, "id")), Js.str(Js.get(c, "appearance")), isEchoDiscovered));
            v.put("char.look", lookLine(visibleLook(Js.str(Js.get(c, "id")), isEchoDiscovered, isEchoRevealed)));
            v.put("char.ageNote", ageNoteLine(Js.str(Js.get(c, "id"))));
            v.put("char.secret", secretLine(Js.str(Js.get(c, "id"))));
            chars.add(tpl.render("dynamic-character", v));
        }
        String charactersText = String.join("\n", chars);

        List<String> allLogs = new ArrayList<>();
        for (String field : List.of("compressedMemories", "narrativeLog")) {
            JsonNode list = Js.getOpt(currentStatus, field);
            if (!Js.truthy(list)) continue;
            if (!list.isArray()) throw new JsTypeError(field + ".map is not a function");
            for (JsonNode log : list) allLogs.add(Js.stripTags(Js.requireString(log, "log")));
        }
        String narrativeLogText = allLogs.isEmpty() ? ""
                : tpl.render("dynamic-narrative-log", Map.of("logs", prefixLines(allLogs)));

        String statusText = "";
        if (Js.truthy(currentStatus)) {
            JsonNode rels = Js.get(currentStatus, "relationships");
            if (Js.isNullish(rels) || !rels.isArray()) throw new JsTypeError("currentStatus.relationships.map is not a function");
            List<String> relTexts = new ArrayList<>();
            for (JsonNode r : rels) {
                relTexts.add("[" + Js.str(Js.get(r, "targetName")) + " -> " + name + ": " + Js.str(Js.get(r, "affinity")) + "]");
            }
            String relJoined = String.join(", ", relTexts);
            JsonNode cyber = Js.get(currentStatus, "cyberware");
            statusText = tpl.render("dynamic-status-a", Map.of(
                            "vitality", Js.str(Js.get(currentStatus, "vitality")),
                            "neuralStability", Js.str(Js.get(currentStatus, "neuralStability")),
                            "injuries", Js.str(Js.get(currentStatus, "injuries")),
                            "profile.name", name))
                    + (relJoined.isEmpty() ? data().noRelationsText() : relJoined)
                    + tpl.render("dynamic-status-b", Map.of(
                            "threatLevel", Js.str(Js.get(currentStatus, "threatLevel")),
                            "cyberware", Js.truthy(cyber) ? Js.str(cyber) : "C.P. (Cognitive Profiler)"));
        }

        Map<String, String> v = new LinkedHashMap<>();
        v.put("profile.name", name);
        v.put("profile.background", Js.str(Js.get(profile, "background")));
        v.put("noaNameRevealInstruction", noaNameRevealInstruction);
        v.put("charactersText", charactersText);
        v.put("extraNpcsText", extraNpcsText);
        v.put("echoLoreInstruction", echoLoreInstruction);
        v.put("narrativeLogText", narrativeLogText);
        v.put("statusText", statusText);
        v.putAll(fixedRuleBlocks(name));
        return tpl.render(fixedRulesInCache ? "dynamic-main-lean" : "dynamic-main", v);
    }

    /**
     * 프롬프트에 줄 인물 외형. Echo는 핵심 인물 목록에도 항상 올라오므로 마주치기 전에는 외형 전체를 빼고,
     * 정체가 공개되기 전에는 기계 몸 단서인 기타 칸을 뺀다 (AI 에게도 비밀을 먼저 주지 않는다).
     */
    private JsonNode visibleLook(String id, boolean echoDiscovered, boolean echoRevealed) {
        JsonNode look = data().lookOf(id);
        if (look == null || !"echo".equals(id)) return look;
        ObjectNode after = data().lookAfterOf(id);
        return echoDiscovered && after != null ? after : look;   // Echo는 등장하기 전에는 전뇌화 전의 외형, 등장하면 전뇌화 후의 외형(몸무게, 기계 몸 단서)
    }

    /** Echo처럼 등장 단계에 따라 외모가 달라지는 인물: 등장 전에는 파일의 외모(부드러운 피부), 등장하면 만난 뒤 외모(금속 질감) */
    private String visibleAppearance(String id, String current, boolean echoDiscovered) {
        String after = data().appearanceAfterOf(id);
        return after != null && "echo".equals(id) && echoDiscovered ? after : current;
    }

    /** 나이 비고 한 줄 (없으면 빈 문자열이라 기존 프롬프트와 같다). 나이 칸은 숫자와 세만 두고 설명은 여기에 둔다 */
    private String ageNoteLine(String id) {
        String note = data().ageNoteOf(id);
        return note == null || note.isBlank() ? "" : "\n- Age note: " + note;
    }

    /** 비밀 설정 한 줄 (없으면 빈 문자열이라 기존 프롬프트와 같다). AI 에게만 주는 지시이며 서사에서 지키되 이용자에게 설명하지 않는다 */
    private String secretLine(String id) {
        String note = data().secretNoteOf(id);
        return note == null || note.isBlank() ? "" : "\n- Secret directive (never explain this to the player; obey it in the narrative): " + note;
    }

    /** 외형 한 줄 (외형이 없으면 빈 문자열이라 기존 프롬프트와 같다). 칸 순서는 인물 파일의 JSON 순서 */
    private static String lookLine(JsonNode look) {
        if (look == null || !look.isObject() || look.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : look.properties()) parts.add(e.getKey() + " " + e.getValue().asString(""));
        return "\n- Look: " + String.join(", ", parts);
    }

    /** Quill 이벤트 키(서버가 넣는 지시와 만남 마일스톤)에 해당하는 지시문 (키가 없으면 빈 문자열) */
    private String quillInstructions(List<String> seen) {
        StringBuilder sb = new StringBuilder();
        for (String[] k : new String[][] {{"RESCUE_DIRECTIVE_ASK", "dynamic-quill-ask"}, {"RESCUE_DIRECTIVE_ACCEPTED", "dynamic-quill-accepted"}, {"RESCUE_DIRECTIVE_ACCEPTED_OTHER", "dynamic-quill-accepted-other"},
                {"RESCUE_DIRECTIVE_DECLINED", "dynamic-quill-declined"}, {"RESCUE_DIRECTIVE_MISSION", "dynamic-quill-mission"},
                {"QUILL_ENCOUNTERED", "dynamic-quill-encountered"}}) {
            if (seen.contains(k[0])) sb.append("\n").append(tpl.raw(k[1]));
        }
        return sb.toString();
    }

    // ===================================================================================== 2패스: 시스템 프롬프트

    /**
     * [3] 2패스 시스템 프롬프트 생성
     *
     * <p>Gemini 캐시 대상.
     *
     * <p>Rowan/Noa/Echo 게이트 문구는 seenMilestones 에 따라 포함 여부 결정.
     */
    public String statusSystemPrompt(JsonNode profile, Boolean easter, Boolean rowan, List<String> seenMilestones) {
        List<String> seen = seenMilestones == null ? List.of() : seenMilestones;
        JsonNode nameNode = Js.get(profile, "name");
        boolean isAlex = CharacterNames.isAlex(nameNode);
        String name = Js.str(nameNode);
        Map<String, String> nameOnly = Map.of("profile.name", name);

        List<String> specs = new ArrayList<>();
        for (JsonNode c : data().legacyLoreData().get("characters")) {
            specs.add(tpl.render("status-legacy-spec", Map.of(
                    "c.name", Js.str(Js.get(c, "name")),
                    "c.tier", Js.str(Js.get(c, "tier")),
                    "c.status", Js.str(Js.get(c, "status")))));
        }

        String modeInstruction = Js.truthy(rowan) ? tpl.raw("status-mode-rowan") : Js.truthy(easter) ? tpl.raw("status-mode-noa") : "";

        String rowanGate = !seen.contains("ROWAN_LOVER_DECEASED") ? tpl.raw("status-rowan-gate") : "";
        String noaGate = !seen.contains("NOA_NAME_REVEALED") ? tpl.raw("status-noa-gate") : "";
        String echoGate = isAlex && !seen.contains("ECHO_REVEALED") ? tpl.raw("status-echo-gate") : "";

        return tpl.render("status-1", Map.of("modeInstruction", modeInstruction, "profile.name", name))
                + rowanGate + "\n" + noaGate + "\n" + echoGate
                + tpl.render("status-3", Map.of("legacySpecs", String.join("\n", specs)))
                + PromptLanguage.directive("response-language");
    }

    // ===================================================================================== 2패스: 턴별 프롬프트

    /**
     * [4] 2패스 턴별 프롬프트 생성 (서사 + 새 상태 추출에 필요한 데이터)
     *
     * <p>현재 상태에서 로그 필드 4종을 제외하고 seenMilestones 를 덮어쓴 JSON 을 포함한다.
     *
     * @throws JsTypeError currentStatus 가 null 이거나 coreData 가 배열이 아닐 때 발생
     */
    public String statusContextPrompt(JsonNode profile, JsonNode currentStatus, String narrative, String userMessage,
                                      JsonNode coreData, String thinkingText, List<String> seenMilestones) {
        List<String> seen = seenMilestones == null ? List.of() : seenMilestones;

        // const { liveCoreData, narrativeLog, fullNarrativeLog, compressedMemories, ...rest } = currentStatus;
        if (Js.isNullish(currentStatus)) throw new JsTypeError("Cannot destructure currentStatus");
        ObjectNode rest = JsonNodeFactory.instance.objectNode();
        if (currentStatus.isObject()) {
            for (Map.Entry<String, JsonNode> e : currentStatus.properties()) {
                switch (e.getKey()) {
                    case "liveCoreData", "narrativeLog", "fullNarrativeLog", "compressedMemories" -> { }
                    default -> rest.set(e.getKey(), e.getValue());
                }
            }
        }
        // { ...rest, seenMilestones } 동작 재현: 기존 키는 위치 유지, 값만 교체
        rest.set("seenMilestones", JsonNodeFactory.instance.arrayNode().addAll(
                seen.stream().map(JsonNodeFactory.instance::stringNode).toList()));

        if (Js.isNullish(coreData) || !coreData.isArray()) throw new JsTypeError("coreData.map is not a function");
        List<String> chars = new ArrayList<>();
        for (JsonNode c : coreData) {
            Map<String, String> v = new LinkedHashMap<>();
            for (String f : List.of("name", "id", "title", "tier", "job", "relation")) v.put("char." + f, Js.str(Js.get(c, f)));
            chars.add(tpl.render("status-character", v));
        }

        Map<String, String> v = new LinkedHashMap<>();
        v.put("charactersText", String.join("\n", chars));
        v.put("statusJson", Js.stringify(rest, 2));
        v.put("profile.name", Js.str(Js.get(profile, "name")));
        v.put("profile.age", Js.str(Js.get(profile, "age")));
        v.put("profile.gender", Js.str(Js.get(profile, "gender")));
        v.put("userMessage", Js.str(userMessage));
        v.put("narrative", Js.str(narrative));
        v.put("thinking", Js.truthy(thinkingText) ? "[ AI_THINKING_PROCESS ]\n" + thinkingText + "\n" : "");
        return tpl.render("status-context", v) + PromptLanguage.directive("response-language-reminder");
    }

    /**
     * [5] 로그 목록을 "- " 접두 줄바꿈 문자열로 결합
     *
     * <p>JS 원본: logs.map 으로 접두를 붙인 뒤 줄바꿈으로 join.
     */
    private static String prefixLines(List<String> logs) {
        List<String> out = new ArrayList<>();
        for (String log : logs) out.add("- " + log);
        return String.join("\n", out);
    }
}
