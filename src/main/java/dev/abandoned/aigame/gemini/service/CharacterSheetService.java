package dev.abandoned.aigame.gemini.service;

import dev.abandoned.aigame.game.PromptLanguage;
import dev.abandoned.aigame.game.StoryTexts;
import static dev.abandoned.aigame.gemini.support.JsValue.*;
import static dev.abandoned.aigame.gemini.support.GeminiPayloads.*;

import dev.abandoned.aigame.gemini.support.GeminiText;
import dev.abandoned.aigame.gemini.support.JsValue.JsTypeError;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.session.logic.NpcMemoryReconciler;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.gemini.template.GeminiTemplates;
import org.springframework.stereotype.Service;

/** 모델로 NPC 캐릭터 시트를 생성하고, 호출/파싱 실패 시 고정 대체 시트로 응답. */
@Service
public class CharacterSheetService {
    private static final Logger log = LoggerFactory.getLogger(CharacterSheetService.class);
    private static final ObjectMapper MAPPER = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern NORMALIZE_MARKS = re("[*_]");
    private static final Pattern NORMALIZE_LEAD = re("^[-*•" + WS_CLASS_BODY + "]+");
    private static final Pattern ANY_WS = re(S);

    private final GameData data;
    private final GeminiGateway gateway;
    private final GeminiTemplates templates;
    private final GeminiCallExecutor executor;
    private final GeminiConfigService configs;

    private final StoryTexts story;

    /** 문구를 직접 만드는 테스트용 (한국어 문구) */
    public CharacterSheetService(GameData data, GeminiGateway gateway, GeminiTemplates templates,
                                     GeminiCallExecutor executor, GeminiConfigService configs) {
        this(data, gateway, templates, executor, configs, StoryTexts.standalone(data));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CharacterSheetService(GameData data, GeminiGateway gateway, GeminiTemplates templates,
                                     GeminiCallExecutor executor, GeminiConfigService configs, StoryTexts story) {
        this.story = story;
        this.data = data;
        this.gateway = gateway;
        this.templates = templates;
        this.executor = executor;
        this.configs = configs;
    }

    /**
     * [1] 코어 캐릭터 목록 요약문 구성 ("- 이름: 직함. 성격" 줄 단위)
     *
     * @throws JsTypeError allCoreData 가 배열이 아닐 때 발생
     */
    private static String coreDataSummary(JsonNode allCoreData) {
        List<String> lines = new ArrayList<>();
        for (JsonNode c : requireArray(allCoreData, "map")) {
            lines.add("- " + str(get(c, "name")) + ": " + str(get(c, "title")) + ". " + str(get(c, "personality")));
        }
        return String.join("\n", lines);
    }

    /**
     * [2] 모델 응답의 캐릭터 시트 파싱
     *
     * 장비(gear)에 C.P. 가 없으면 ", C.P. (Cognitive Profiler)" 를 덧붙인다.
     *
     * @throws JsTypeError 결과가 객체가 아니거나 gear 가 문자열/배열이 아닌 truthy 값일 때 발생
     */
    private ObjectNode parseCharacterSheet(GeminiGateway.Response response) {
        String t = responseText(response);
        String jsonText = GeminiText.extractJson(t == null || t.isEmpty() ? "{}" : t);
        JsonNode parsed = MAPPER.readTree(jsonText);
        if (!parsed.isObject()) throw new JsTypeError("character sheet is not an object");
        ObjectNode d = (ObjectNode) parsed;
        JsonNode gear = opt(d, "gear");
        if (truthy(gear)) {
            boolean hasCp = gear.isString() ? gear.stringValue().contains("C.P.") : gear.isArray() ? includes(gear, text("C.P.")) : unsupportedIncludes();
            if (!hasCp) d.put("gear", str(gear) + ", C.P. (Cognitive Profiler)");
        }
        return d;
    }

    /** [3] JS 동작 재현 (문자열/배열이 아닌 gear 에 includes 호출 시 TypeError) */
    private static boolean unsupportedIncludes() { throw new JsTypeError("data.gear.includes is not a function"); }

    /**
     * [4] 사용자 정의 캐릭터 시트 생성
     *
     * 실패 시 프로필 값을 채운 대체 시트(id: custom_fallback_*)를 반환한다. 성공 시 id 는 custom_npc_* 로 부여.
     */
    public ObjectNode analyzeCustomCharacter(JsonNode profile, JsonNode playerProfile, JsonNode allCoreData) {
        String summary = coreDataSummary(allCoreData);
        String prompt = templates.render("analyze-custom-character", Map.of(
                "name", str(get(profile, "name")),
                "age", str(or(opt(profile, "age"), text(story.get("story.sheet_ai_generated")))),
                "gender", str(get(profile, "gender")),
                "tier", str(get(profile, "tier")),
                "cyberware", str(or(opt(profile, "cyberware"), text(story.get("story.sheet_ai_generated")))),
                "background", str(get(profile, "background")),
                "playerName", str(get(playerProfile, "name")),
                "playerBackground", str(get(playerProfile, "background")),
                "coreDataSummary", summary));
        try {
            String directive = PromptLanguage.directive("response-language-plain");   // 실행기는 다른 스레드에서 돌아 언어 범위가 없으므로 미리 읽어 둔다
            GeminiGateway.Response response = executor.execute(() -> gateway.generateContent(data.narrativeModel(), single(prompt + directive), configs.characterSheet()));
            ObjectNode d = parseCharacterSheet(response);
            ObjectNode result = spreadCopy(d);
            tidyBackground(result);
            result.put("id", "custom_npc_" + System.currentTimeMillis());
            return result;
        } catch (RuntimeException e) {
            log.error("Failed to parse custom analysis or API error", e);
            ObjectNode o = obj();
            o.put("id", "custom_fallback_" + System.currentTimeMillis());
            put(o, "name", opt(profile, "name"));
            o.put("title", story.get("story.sheet_unregistered"));
            put(o, "age", opt(profile, "age"));
            put(o, "gender", opt(profile, "gender"));
            put(o, "tier", opt(profile, "tier"));
            o.put("origin", story.get("story.sheet_unknown"));
            o.put("job", story.get("story.sheet_solo"));
            o.put("relation", story.get("story.sheet_outsider"));
            o.put("appearance", story.get("story.sheet_outfit"));
            JsonNode cyberware = opt(profile, "cyberware");
            o.put("gear", (truthy(cyberware) ? str(cyberware) + ", " : "") + "C.P. (Cognitive Profiler)");
            o.put("personality", story.get("story.sheet_personality"));
            put(o, "background", opt(profile, "background"));
            return o;
        }
    }

    /**
     * [4-1] 시트 배경 문단 구분 보정
     *
     * 줄바꿈 연속(1개 이상)을 빈 줄 하나로 통일하고 줄 끝 공백과 앞뒤 공백을 제거. 줄바꿈이 전혀 없는 본문은 나누지 않음.
     * background 가 문자열이 아니면 변경 없음.
     *
     * @param sheet 모델이 만든 캐릭터 시트 (제자리 수정)
     */
    static void tidyBackground(ObjectNode sheet) {
        JsonNode bg = sheet.get("background");
        if (bg == null || !bg.isString()) return;
        String tidy = bg.stringValue().replace("\r\n", "\n").replaceAll("[ \\t]*\\n\\s*", "\n\n").strip();
        sheet.put("background", tidy);
    }

    /**
     * [5] 이름 비교용 정규화 (강조 기호, 앞쪽 장식, 괄호 이후, 공백 제거)
     *
     * @throws JsTypeError 문자열이 아닐 때 발생
     */
    private static String normalizeName(JsonNode name) {
        if (!isString(name)) throw new JsTypeError("name.replace is not a function");
        String s = NORMALIZE_MARKS.matcher(name.stringValue()).replaceAll("");
        s = s.split("\\(", -1)[0];
        s = NORMALIZE_LEAD.matcher(s).replaceAll("");
        s = ANY_WS.matcher(s).replaceAll("");
        return trim(s);
    }

    /**
     * [6] NPC 의 핵심 캐릭터 승격 시트 생성
     *
     * 정규화한 이름이 기존 코어 캐릭터와 같으면 기존 시트 갱신 프롬프트(id 유지), 아니면 신규 프롬프트를 사용한다.
     * 실패 시 NPC 정보 기반 대체 시트를 반환한다.
     */
    public ObjectNode promoteNPCToCore(JsonNode npcNameNode, JsonNode playerProfile, JsonNode currentStatus, JsonNode allCoreData) {
        JsonNode npc = null;
        for (JsonNode n : requireArray(get(currentStatus, "npcs"), "find")) if (strictEq(get(n, "name"), npcNameNode)) { npc = n; break; }
        JsonNode relationship = null;
        for (JsonNode r : requireArray(get(currentStatus, "relationships"), "find")) if (strictEq(get(r, "targetName"), npcNameNode)) { relationship = r; break; }
        JsonNode memoryMap = get(currentStatus, "npcMemory");
        JsonNode exactMemory = get(memoryMap, str(npcNameNode));
        JsonNode foundMemory = truthy(exactMemory) ? exactMemory : NpcMemoryReconciler.find(memoryMap, str(npcNameNode));   // 괄호와 띄어쓰기만 다른 키도 같은 인물로 조회
        JsonNode memory = or(foundMemory != null ? foundMemory : exactMemory, text(story.get("story.sheet_no_memory")));

        String normalizedNpcName = normalizeName(npcNameNode);
        JsonNode existingCoreNPC = null;
        for (JsonNode c : requireArray(allCoreData, "find")) if (normalizeName(get(c, "name")).equals(normalizedNpcName)) { existingCoreNPC = c; break; }
        boolean isUpdatingExisting = existingCoreNPC != null;

        String summary = coreDataSummary(allCoreData);
        String affinity = str(or(opt(relationship, "affinity"), num(0)));

        Map<String, String> values = new LinkedHashMap<>();
        String prompt;
        if (isUpdatingExisting) {
            for (String k : List.of("name", "title", "age", "gender", "tier", "origin", "job", "relation", "appearance", "gear", "personality", "background")) {
                values.put(k, str(get(existingCoreNPC, k)));
            }
            values.put("affinity", affinity);
            values.put("memory", str(memory));
            values.put("playerName", str(get(playerProfile, "name")));
            values.put("playerBackground", str(get(playerProfile, "background")));
            prompt = templates.render("promote-update-existing", values);
        } else {
            values.put("name", str(or(opt(npc, "name"), npcNameNode)));
            values.put("age", str(or(opt(npc, "age"), text(story.get("story.sheet_ai_generated")))));
            values.put("gender", str(or(opt(npc, "gender"), text(story.get("story.sheet_ai_generated")))));
            values.put("tier", str(or(opt(npc, "tier"), text(story.get("story.sheet_ai_generated")))));
            values.put("specialty", str(or(opt(npc, "specialty"), text(story.get("story.sheet_ai_generated")))));
            values.put("status", str(or(opt(npc, "status"), text(story.get("story.sheet_unknown")))));
            values.put("affinity", affinity);
            values.put("memory", str(memory));
            values.put("playerName", str(get(playerProfile, "name")));
            values.put("playerBackground", str(get(playerProfile, "background")));
            values.put("coreDataSummary", summary);
            prompt = templates.render("promote-new", values);
        }

        final JsonNode existing = existingCoreNPC;
        final JsonNode npcFinal = npc;
        try {
            String directive = PromptLanguage.directive("response-language-plain");   // 실행기는 다른 스레드에서 돌아 언어 범위가 없으므로 미리 읽어 둔다
            GeminiGateway.Response response = executor.execute(() -> gateway.generateContent(data.narrativeModel(), single(prompt + directive), configs.characterSheet()));
            ObjectNode d = parseCharacterSheet(response);
            ObjectNode result = spreadCopy(d);
            tidyBackground(result);
            if (isUpdatingExisting) put(result, "id", get(existing, "id")); else result.put("id", "custom_npc_" + System.currentTimeMillis());
            return result;
        } catch (RuntimeException e) {
            log.error("Failed to parse custom analysis or API error", e);
            ObjectNode o = obj();
            if (isUpdatingExisting) put(o, "id", get(existing, "id")); else o.put("id", "custom_fallback_" + System.currentTimeMillis());
            put(o, "name", npcNameNode);
            o.put("title", story.get("story.sheet_promoted_title"));
            o.put("age", str(or(opt(npcFinal, "age"), text(story.get("story.sheet_unknown")))));
            o.put("gender", str(or(opt(npcFinal, "gender"), text(story.get("story.sheet_unknown")))));
            o.put("tier", str(or(opt(npcFinal, "tier"), text(story.get("story.sheet_unknown")))));
            o.put("origin", story.get("story.sheet_unknown"));
            o.put("job", str(or(opt(npcFinal, "specialty"), text(story.get("story.sheet_solo")))));
            o.put("relation", story.get("story.sheet_outsider"));
            o.put("appearance", story.get("story.sheet_outfit"));
            o.put("gear", "C.P. (Cognitive Profiler)");
            o.put("personality", story.get("story.sheet_personality"));
            put(o, "background", memory);
            return o;
        }
    }
}
