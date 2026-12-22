package dev.abandoned.aigame.gemini.service;

import static dev.abandoned.aigame.gemini.support.JsValue.*;
import static dev.abandoned.aigame.gemini.support.GeminiPayloads.*;

import dev.abandoned.aigame.gemini.support.GeminiText;
import dev.abandoned.aigame.gemini.support.PromptCapture;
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
import dev.abandoned.aigame.game.PromptLanguage;
import dev.abandoned.aigame.game.PromptService;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.gemini.template.GeminiTemplates;
import org.springframework.stereotype.Service;

/**
 * AI 게임 마스터 오케스트레이션: 서사 생성(1단계), 상태 추출/병합/조립(2단계), 로그 압축, 임베딩, 캐시 조회.
 * 요청 본문은 타입 없는 JSON 이며 JS 원본의 undefined/TypeError 동작을 그대로 재현한다.
 * 요청/응답 본문은 클라이언트의 타입 없는 게임 상태 JSON 을 의도적으로 그대로 사용한다.
 * 클라이언트와 모델이 보낸 값 그대로를 대상으로 규칙을 적용 (골든 마스터 테스트 참고).
 */
@Service
public class GeminiService {
    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    /** 임베딩 모델 이름 (단가표 조회 키와 같은 값) */
    public static final String EMBEDDING_MODEL = "gemini-embedding-2-preview";

    /** 요약 결과가 비었을 때 돌려주는 문구. 호출한 쪽은 이 값을 기억으로 저장하지 말고 실패로 처리할 것 */
    public static final String COMPRESS_FAILED = "기억 압축 실패.";

    /** 모델이 만든 텍스트와 그 호출의 사용량 (usage 는 없으면 null). 비용 기록용. */
    public record Generated(String text, JsonNode usage) {}

    private static final ObjectMapper MAPPER = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private static final Pattern THINK_TAG = re("<" + S + "*think" + S + "*>([\\s\\S]*?)(?:<" + S + "*/" + S + "*think" + S + "*>|\\z)", Pattern.CASE_INSENSITIVE);
    private static final Pattern THINK_TAG_BLOCK = re("<" + S + "*think" + S + "*>[\\s\\S]*?(?:<" + S + "*/" + S + "*think" + S + "*>|\\z)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_TAGS = re("<[^>]*>?");

    private final GameData data;
    private final PromptService prompts;
    private final GeminiGateway gateway;
    private final GeminiTemplates templates;
    private final GeminiCallExecutor executor;
    private final GeminiConfigService configs;
    private final CharacterSheetService characters;
    private final OverrideInstructionService overrideInstructions;
    private final StatusMergeService statusMerge;
    private final MilestoneService milestoneService;
    private final StatusAssemblyService assembly;

    public GeminiService(GameData data, PromptService prompts, GeminiGateway gateway, GeminiTemplates templates,
                             GeminiCallExecutor executor, GeminiConfigService configs, CharacterSheetService characters,
                             OverrideInstructionService overrideInstructions, StatusMergeService statusMerge,
                             MilestoneService milestoneService, StatusAssemblyService assembly) {
        this.data = data;
        this.prompts = prompts;
        this.gateway = gateway;
        this.templates = templates;
        this.executor = executor;
        this.configs = configs;
        this.characters = characters;
        this.overrideInstructions = overrideInstructions;
        this.statusMerge = statusMerge;
        this.milestoneService = milestoneService;
        this.assembly = assembly;
    }

    /**
     * [1] 게임 시작용 서사/상태 컨텍스트 캐시 생성
     *
     * @return 단계별 cacheName / cacheHash
     */
    public ObjectNode initializeChat(JsonNode profile, JsonNode easter, JsonNode rowan, List<String> seen, String lang) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(lang)) {
            return initializeChat(profile, easter, rowan, seen);
        }
    }

    /** [1-1] 게임 시작용 컨텍스트 캐시 생성 (기본 언어) */
    public ObjectNode initializeChat(JsonNode profile, JsonNode easter, JsonNode rowan, List<String> seen) {
        GeminiConfigService.Result n = configs.narrative(profile, NullNode.getInstance(), NullNode.getInstance(), easter, rowan, seen, null);
        GeminiConfigService.Result s = configs.status(profile, NullNode.getInstance(), NullNode.getInstance(), easter, rowan, seen);
        ObjectNode result = obj();
        result.set("cacheName", pair("narrative", text(n.cacheName()), "status", text(s.cacheName())));
        result.set("cacheHash", pair("narrative", text(n.cacheHash()), "status", text(s.cacheHash())));
        return result;
    }


    /**
     * [2] 1단계: 서사 텍스트와 모델 사고 내용 생성
     *
     * 히스토리 정제 후 오버라이드 지침, 장기 기억, 대기 중인 주입 문구를 합친 메시지로 모델을 호출한다.
     * 사고 파트가 없으면 본문의 think 태그에서 사고 내용을 분리한다.
     *
     * @param body 클라이언트 게임 상태 JSON
     * @return narrative, thinking, sources, cacheName, cacheHash, usage
     */
    public ObjectNode sendMessageNarrative(JsonNode body) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(body.path("language").asString(""))) {
            return narrative(body);
        }
    }

    /** [2-1] 1단계 본처리 (게임 언어 범위 안에서 실행) */
    private ObjectNode narrative(JsonNode body) {
        JsonNode message = body.path("message");
        JsonNode history = body.path("history");
        JsonNode profile = body.path("profile");
        JsonNode currentStatus = body.path("currentStatus");
        JsonNode coreData = body.path("coreData");
        JsonNode relationships = body.path("relationships");
        JsonNode tierOverrides = body.path("tierOverrides");
        JsonNode cacheNames = body.path("cacheNames");
        JsonNode cacheHashes = body.path("cacheHashes");
        JsonNode easter = flag(body, "isEasterEggActive");
        JsonNode rowan = flag(body, "isRowanEasterEggActive");
        List<String> seen = milestones(body.path("seenMilestones"));
        JsonNode relevantMemories = body.path("relevantMemories");

        JsonNode narrativeCacheName = get(cacheNames, "narrative");
        JsonNode narrativeCacheHash = truthy(cacheHashes) ? get(cacheHashes, "narrative") : NullNode.getInstance();

        GeminiConfigService.Result cfg = configs.narrative(profile, narrativeCacheName, narrativeCacheHash, easter, rowan, seen, message);

        String dynamicPrompt = prompts.dynamicNarrativePrompt(profile, coreData, relationships, tierOverrides, currentStatus, on(easter), on(rowan), seen);

        // JS 동작 재현: chats.create({ history }) 가 전송 전에 히스토리를 먼저 검증
        ArrayNode contentsProbe = contentsFor(history, "");
        contentsProbe.remove(contentsProbe.size() - 1);

        String memoryInjection = "";
        if (relevantMemories.isArray() && relevantMemories.size() > 0) {
            List<String> mem = new ArrayList<>();
            for (JsonNode m : relevantMemories) mem.add(undefined(m) || m.isNull() ? "" : str(m));
            memoryInjection = "\n\n" + data.forLanguage(PromptLanguage.current()).memoryRecoveryHeader() + "\n" + String.join("\n---\n", mem) + "\n";
        }

        // 서버가 고른 장면 관련 인물 기억 (필드가 없거나 비어 있으면 요청은 이전과 동일)
        String npcMemoryNotes = "";
        JsonNode noteList = body.path("npcMemoryNotes");
        if (noteList.isArray() && noteList.size() > 0) {
            List<String> lines = new ArrayList<>();
            for (JsonNode n : noteList) lines.add("- " + str(n.path("name")) + ": " + str(n.path("memory")));
            npcMemoryNotes = templates.render("narrative-npc-memory", Map.of("notes", String.join("\n", lines)));
        }

        OverrideInstructionService.Overrides overrides = overrideInstructions.compute(currentStatus);
        String rowanOverride = overrides.rowanOverride();
        String noaOverride = overrides.noaOverride();
        String rowanDeactivation = overrides.rowanDeactivation();
        String noaDeactivation = overrides.noaDeactivation();

        Map<String, String> v = new LinkedHashMap<>();
        v.put("dynamicPrompt", dynamicPrompt);
        v.put("memoryInjection", memoryInjection);
        v.put("npcMemoryNotes", npcMemoryNotes);
        v.put("rowanOverride", rowanOverride);
        v.put("noaOverride", noaOverride);
        v.put("rowanDeactivation", rowanDeactivation);
        v.put("noaDeactivation", noaDeactivation);
        v.put("message", str(message));
        String fullMessage;
        JsonNode pending = opt(currentStatus, "pendingNarrativeInjection");
        if (truthy(pending)) {
            v.put("injection", str(pending));
            fullMessage = templates.render("narrative-message-injection", v);
        } else {
            fullMessage = templates.render("narrative-message", v);
        }
        fullMessage = fullMessage + prompts.languageReminder();   // 기본 언어는 빈 문자열

        ArrayNode contents = contentsFor(history, fullMessage);
        if (PromptCapture.active()) {
            capturePass1(contents, cfg, v, truthy(pending), profile, easter, rowan, seen);
        }
        GeminiGateway.Response response;
        try {
            response = executor.execute(() -> gateway.generateContent(data.narrativeModel(), contents, cfg.config()));
        } catch (RuntimeException e) {
            log.error("Narrative Generation API Error", e);
            throw e;
        }

        List<GeminiGateway.ResponsePart> parts = candidateParts(response, "Empty narrative response");

        String thinkingText = joinText(parts, true, "\n");
        String narrativeText = joinText(parts, false, "");

        if (thinkingText.isEmpty()) {
            var m = THINK_TAG.matcher(narrativeText);
            if (m.find() && !trim(m.group(1)).isEmpty()) {
                thinkingText = trim(m.group(1));
                narrativeText = trim(THINK_TAG_BLOCK.matcher(narrativeText).replaceAll(""));
            }
        }

        ObjectNode result = obj();
        result.put("narrative", narrativeText);
        result.put("thinking", thinkingText);
        result.set("sources", F.arrayNode());
        result.set("cacheName", pair("narrative", text(cfg.cacheName()), "status", opt(cacheNames, "status")));
        result.set("cacheHash", pair("narrative", text(cfg.cacheHash()), "status", truthy(cacheHashes) ? opt(cacheHashes, "status") : NullNode.getInstance()));
        result.set("usage", response.usage() != null ? usageNode(response.usage(), thinkingText) : NullNode.getInstance());
        return result;
    }


    /**
     * [2-1] 서사 패스 요청 텍스트 수집 (개발자 턴 한정)
     *
     * 템플릿 변수는 템플릿 등장 순서대로 나열해 렌더링된 마지막 메시지를 구성 요소로 나눈다.
     */
    private void capturePass1(ArrayNode contents, GeminiConfigService.Result cfg, Map<String, String> v, boolean injected,
                              JsonNode profile, JsonNode easter, JsonNode rowan, List<String> seen) {
        List<String[]> order = new ArrayList<>();
        order.add(new String[]{"DYNAMIC", v.get("dynamicPrompt")});
        if (injected) order.add(new String[]{"INJECTION", v.get("injection")});
        order.add(new String[]{"MEMORY", v.get("memoryInjection")});
        order.add(new String[]{"NPC_MEMORY", v.get("npcMemoryNotes")});
        order.add(new String[]{"OVERRIDE", v.get("rowanOverride")});
        order.add(new String[]{"OVERRIDE", v.get("noaOverride")});
        order.add(new String[]{"OVERRIDE", v.get("rowanDeactivation")});
        order.add(new String[]{"OVERRIDE", v.get("noaDeactivation")});
        order.add(new String[]{"USER_INPUT", v.get("message")});
        String system = systemText(cfg, true, profile, easter, rowan, seen);
        PromptCapture.add(new PromptCapture.Pass(1, data.narrativeModel(), cfg.config().has("cachedContent"),
                PromptCapture.narrativeParts(system, contents, order)));
    }

    /**
     * [2-2] 시스템 지침 본문 조회 (캐시 사용 시 같은 함수로 재생성, 캐시는 내용 해시 기준이라 동일 본문)
     */
    private String systemText(GeminiConfigService.Result cfg, boolean narrative, JsonNode profile, JsonNode easter, JsonNode rowan, List<String> seen) {
        JsonNode inline = cfg.config().get("systemInstruction");
        if (inline != null && inline.isString()) return inline.asString("");
        return narrative ? prompts.staticNarrativePrompt(profile, on(easter), on(rowan), seen)
                : prompts.statusSystemPrompt(profile, on(easter), on(rowan), seen);
    }

    /** [3] 2단계: 서사에서 새 GameStatus 추출 후 턴 응답 조립 */
    public ObjectNode sendMessageStatus(JsonNode body) { return processStatusAndAssemble(body, false); }

    /** [4] 첫 상태 추출이 실패한 서사에 대해 2단계 재실행 (sources 는 빈 배열로 초기화) */
    public ObjectNode retryStatus(JsonNode body) { return processStatusAndAssemble(body, true); }

    /**
     * [5] 2단계 처리: 상태 JSON 추출, 마일스톤 감지, 병합, 효과 적용, 응답 조립
     *
     * 어느 단계든 RuntimeException 이면 예외를 던지지 않고 pass2Failed 응답(서사, 캐시 정보, 감지된 마일스톤)을 반환해 클라이언트가 재시도하게 한다.
     *
     * @param retry true 면 재시도 요청 (sources 를 비움)
     */
    private ObjectNode processStatusAndAssemble(JsonNode body, boolean retry) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(body.path("language").asString(""))) {
            return statusAndAssemble(body, retry);
        }
    }

    /** [5-1] 2단계 본처리 (게임 언어 범위 안에서 실행) */
    private ObjectNode statusAndAssemble(JsonNode body, boolean retry) {
        String message = str(body.path("message"));
        StringBuilder narrativeText = new StringBuilder(str(body.path("narrativeText")));
        String thinkingText = str(body.path("thinkingText"));
        JsonNode profile = body.path("profile");
        JsonNode currentStatus = body.path("currentStatus");
        JsonNode coreData = body.path("coreData");
        JsonNode cacheNames = body.path("cacheNames");
        JsonNode cacheHashes = body.path("cacheHashes");
        JsonNode sources = retry ? F.arrayNode() : body.path("sources");
        JsonNode easter = flag(body, "isEasterEggActive");
        JsonNode rowan = flag(body, "isRowanEasterEggActive");
        List<String> seen = milestones(body.path("seenMilestones"));
        JsonNode messageNode = body.path("message");
        JsonNode narrativeNode = body.path("narrativeText");
        JsonNode thinkingNode = body.path("thinkingText");

        JsonNode newStatusCacheName = get(cacheNames, "status");
        JsonNode newStatusCacheHash = truthy(cacheHashes) ? get(cacheHashes, "status") : NullNode.getInstance();
        JsonNode statusThinking = text("");
        JsonNode usage = NullNode.getInstance();
        List<String> newMilestones = new ArrayList<>();
        ObjectNode newGameStatus;

        try {
            GeminiConfigService.Result cfg = configs.status(profile, newStatusCacheName, newStatusCacheHash, easter, rowan, seen);
            newStatusCacheName = text(cfg.cacheName());
            newStatusCacheHash = text(cfg.cacheHash());

            String statusContext = prompts.statusContextPrompt(profile, currentStatus, narrativeText.toString(), message, coreData,
                    truthy(thinkingNode) ? str(thinkingNode) : null, seen);

            if (PromptCapture.active()) {
                String system = systemText(cfg, false, profile, easter, rowan, seen);
                PromptCapture.add(new PromptCapture.Pass(2, data.statusModel(), cfg.config().has("cachedContent"), PromptCapture.statusParts(system, statusContext)));
            }
            GeminiGateway.Response response = executor.execute(() -> gateway.generateContent(data.statusModel(), single(statusContext), cfg.config()));
            List<GeminiGateway.ResponsePart> parts = candidateParts(response, "Empty status JSON response");

            String nativeThoughts = joinText(parts, true, "\n");
            String rawText = joinText(parts, false, "");

            ObjectNode parsedData;
            String jsonText = "";
            try {
                jsonText = GeminiText.extractJson(rawText.isEmpty() ? "{}" : rawText);
                JsonNode parsed = MAPPER.readTree(jsonText);
                if (!parsed.isObject()) throw new JsTypeError("status JSON is not an object");
                parsedData = (ObjectNode) parsed;
            } catch (RuntimeException parseErr) {
                // 스토리 내용이므로 로그에는 길이만 기록
                log.error("[JSON Parse Error] raw {} chars, extracted {} chars", rawText.length(), jsonText.length());
                throw new RuntimeException("Failed to parse Status JSON: " + parseErr.getMessage());
            }

            if (!nativeThoughts.isEmpty()) {
                JsonNode t = opt(parsedData, "thinking");
                parsedData.put("thinking", nativeThoughts + (truthy(t) ? "\n\n" + str(t) : ""));
            }
            statusThinking = or(opt(parsedData, "thinking"), text(""));

            if (response.usage() != null) usage = usageNode(response.usage(), str(statusThinking).isEmpty() ? "" : str(statusThinking));

            String narrative = narrativeText.toString();
            newMilestones.addAll(milestoneService.detect(narrative, profile, seen));

            narrativeText = new StringBuilder(milestoneService.stripTags(narrative));

            List<String> effectiveMilestones = new ArrayList<>(seen);
            effectiveMilestones.addAll(newMilestones);
            newGameStatus = statusMerge.merge(parsedData, currentStatus, coreData, profile, effectiveMilestones);

            milestoneService.applyEffects(newGameStatus, narrativeText, currentStatus, profile, seen, effectiveMilestones, newMilestones);
        } catch (RuntimeException error) {
            log.error("Status Generation Error", error);
            ObjectNode failed = obj();
            failed.put("pass2Failed", true);
            failed.put("narrative", narrativeText.toString());
            failed.set("cacheName", pair("narrative", opt(cacheNames, "narrative"), "status", newStatusCacheName));
            failed.set("cacheHash", pair("narrative", truthy(cacheHashes) ? opt(cacheHashes, "narrative") : NullNode.getInstance(), "status", newStatusCacheHash));
            failed.set("newMilestones", stringArray(newMilestones));
            return failed;
        }

        return assembly.assemble(new StatusAssemblyService.Request(narrativeText, newGameStatus, profile, coreData, currentStatus, statusThinking, sources,
                cacheNames, cacheHashes, newStatusCacheName, newStatusCacheHash, usage, newMilestones));
    }


    /**
     * [6] 오래된 서사 로그를 짧은 장기 기억으로 요약 (원본과 같은 프롬프트, 원본 비교 테스트가 고정한 레거시 경로)
     *
     * 로그의 HTML 태그를 제거하고 번호를 붙여 압축 프롬프트로 요약한다.
     *
     * @return 요약문, 비어 있으면 {@link #COMPRESS_FAILED}
     * @throws JsTypeError logs 가 배열이 아니거나 문자열이 아닌 항목이 있을 때 발생
     */
    public String summarizeLogs(JsonNode logs) {
        return summarize(logs, "compress-logs").text();
    }

    /**
     * [6-0] 오래된 서사 로그를 장기 기억 한 덩어리로 요약 (게임 진행용, 고유명사와 약속 보존 지침)
     *
     * 로그 처리는 [6] 과 같고 프롬프트만 compress-memory (서문 금지, 글자 수 상한, 보존 항목 지정).
     *
     * @return 요약문(비어 있으면 {@link #COMPRESS_FAILED})과 호출 사용량
     * @throws JsTypeError logs 가 배열이 아니거나 문자열이 아닌 항목이 있을 때 발생
     */
    public Generated summarizeForMemory(JsonNode logs) {
        return summarize(logs, "compress-memory");
    }

    /** [6-0-1] 장기 기억 요약 (게임 언어로 작성) */
    public Generated summarizeForMemory(JsonNode logs, String lang) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(lang)) {
            return summarize(logs, "compress-memory");
        }
    }

    /** [6-00] 로그 정리 후 템플릿으로 요약 호출 (공용) */
    private Generated summarize(JsonNode logs, String template) {
        List<String> clean = new ArrayList<>();
        for (JsonNode l : requireArray(logs, "map")) {
            if (!isString(l)) throw new JsTypeError("log.replace is not a function");
            clean.add(HTML_TAGS.matcher(l.stringValue()).replaceAll(""));
        }
        List<String> numbered = new ArrayList<>();
        for (int i = 0; i < clean.size(); i++) numbered.add((i + 1) + ". " + clean.get(i));
        String prompt = templates.render(template, Map.of("logs", String.join("\n", numbered))) + PromptLanguage.directive("response-language-plain");

        return generate(prompt);
    }

    /** [6-000] 상태 모델로 단발 호출해 본문과 사용량 반환 (본문이 비면 COMPRESS_FAILED) */
    private Generated generate(String prompt) {
        GeminiGateway.Response response = executor.execute(() -> gateway.generateContent(data.statusModel(), single(prompt), null));
        String t = responseText(response);
        String trimmed = t == null ? "" : trim(t);
        JsonNode usage = response.usage() != null ? usageNode(response.usage(), "") : null;
        return new Generated(trimmed.isEmpty() ? COMPRESS_FAILED : trimmed, usage);
    }

    /**
     * [6-1] 여러 장기 기억 요약을 시간순 하나의 줄거리로 병합
     *
     * 번호를 붙여 병합 프롬프트로 하나의 줄거리로 합친다. 앞뒤 공백 제거.
     *
     * @param memories 병합할 요약 문자열 배열 (오래된 순)
     * @param maxChars 결과 글자 수 상한 (프롬프트에 지시)
     * @return 병합문(비어 있으면 {@link #COMPRESS_FAILED})과 호출 사용량
     * @throws JsTypeError memories 가 배열이 아니거나 문자열이 아닌 항목이 있을 때 발생
     */
    public Generated mergeMemories(JsonNode memories, int maxChars, String lang) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(lang)) {
            return mergeMemories(memories, maxChars);
        }
    }

    /** [6-1-1] 장기 기억 병합 (기본 언어) */
    public Generated mergeMemories(JsonNode memories, int maxChars) {
        List<String> numbered = new ArrayList<>();
        int n = 0;
        for (JsonNode m : requireArray(memories, "map")) {
            if (!isString(m)) throw new JsTypeError("memory.replace is not a function");
            numbered.add((++n) + ". " + HTML_TAGS.matcher(m.stringValue()).replaceAll(""));
        }
        String prompt = templates.render("merge-memories", Map.of("memories", String.join("\n\n", numbered), "limit", String.valueOf(maxChars)))
                + PromptLanguage.directive("response-language-plain");
        return generate(prompt);
    }

    /** [7] 텍스트 임베딩 벡터 생성 (실패 시 로그 후 예외 재전달) */
    public List<Double> generateEmbedding(String textToEmbed) {
        try {
            return gateway.embed(EMBEDDING_MODEL, textToEmbed);
        } catch (RuntimeException e) {
            log.error("Embedding API Error", e);
            throw e;
        }
    }

    /** [8] 이 API 키의 Gemini 컨텍스트 캐시 전체 조회 (관리자 전용, 실패 시 로그 후 빈 배열) */
    public JsonNode listAllCaches() {
        try {
            return gateway.listCachesRaw();
        } catch (RuntimeException e) {
            log.error("List Caches Error", e);
            return F.arrayNode();
        }
    }

    /** [9] 사용자 정의 캐릭터 시트 분석 */
    public ObjectNode analyzeCustomCharacter(JsonNode profile, JsonNode playerProfile, JsonNode allCoreData) {
        return characters.analyzeCustomCharacter(profile, playerProfile, allCoreData);
    }

    /** [9-1] 사용자 정의 캐릭터 시트 분석 (게임 언어로 작성) */
    public ObjectNode analyzeCustomCharacter(JsonNode profile, JsonNode playerProfile, JsonNode allCoreData, String lang) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(lang)) {
            return characters.analyzeCustomCharacter(profile, playerProfile, allCoreData);
        }
    }

    /** [10] NPC 의 핵심 캐릭터 승격 시트 생성 */
    public ObjectNode promoteNPCToCore(JsonNode npcName, JsonNode playerProfile, JsonNode currentStatus, JsonNode allCoreData) {
        return characters.promoteNPCToCore(npcName, playerProfile, currentStatus, allCoreData);
    }

    /** [10-1] NPC 의 핵심 캐릭터 승격 시트 생성 (게임 언어로 작성) */
    public ObjectNode promoteNPCToCore(JsonNode npcName, JsonNode playerProfile, JsonNode currentStatus, JsonNode allCoreData, String lang) {
        try (PromptLanguage.Scope ignored = PromptLanguage.use(lang)) {
            return characters.promoteNPCToCore(npcName, playerProfile, currentStatus, allCoreData);
        }
    }
}
