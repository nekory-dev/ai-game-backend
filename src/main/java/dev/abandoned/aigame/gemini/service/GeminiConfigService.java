package dev.abandoned.aigame.gemini.service;

import static dev.abandoned.aigame.gemini.support.JsValue.*;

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
import dev.abandoned.aigame.game.PromptService;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import org.springframework.stereotype.Service;

/**
 * 서사/상태/캐릭터 시트 생성 설정 구성과 컨텍스트 캐시 재사용/생성 처리. 캐시 실패 시에도 캐시 없이 진행.
 *
 * 단계별 생성 설정 구성과 설정이 가리키는 Gemini 컨텍스트 캐시 관리 명세.
 */
@Service
public class GeminiConfigService {

    /** @param config 요청 설정, 캐시를 쓰지 않으면 {@code cacheName}/{@code cacheHash} 는 "" */
    public record Result(ObjectNode config, String cacheName, String cacheHash) {}

    private static final Logger log = LoggerFactory.getLogger(GeminiConfigService.class);
    private static final String TTL = "600s";

    private static final ObjectMapper MAPPER = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final GameData data;
    private final PromptService prompts;
    private final GeminiGateway gateway;

    /** 캐시 키에 프롬프트가 읽는 모든 마일스톤을 포함할지 여부 (GeminiText.generateCacheHash 참고) */
    private final boolean strictCacheKey;

    /**
     * 서비스 실제 동작 여부: true 면 서사/상태 캐시 표시명을 단계별로 구분하고, 서사 모델 종류에 맞춰 띵킹 설정을 보낸다.
     * false(원본 Node 서버 동작, 녹화 시나리오 기준)는 표시명이 해시 그대로이고 띵킹 설정은 항상 thinkingLevel 이다.
     */
    private final boolean stageSeparated;
    /** 2.5 계열 서사 모델의 띵킹 예산(최대 토큰): 일반 메시지, 단순 메시지 */
    private final int thinkingBudget;
    private final int simpleThinkingBudget;
    /** 3 계열 서사 모델의 일반 메시지 띵킹 수준 (minimal, low, medium, high, 기본 low). 단순 메시지는 항상 low */
    private final String thinkingLevel;

    /** 원본 Node 서버 동작 (녹화 시나리오 기준, strict 키 비활성, 단계 구분 없음) */
    public GeminiConfigService(GameData data, PromptService prompts, GeminiGateway gateway) {
        this(data, prompts, gateway, false, false, 2000, 512, "medium");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GeminiConfigService(GameData data, PromptService prompts, GeminiGateway gateway,
                                   @org.springframework.beans.factory.annotation.Value("${app.strict-cache-key:true}") boolean strictCacheKey,
                                   @org.springframework.beans.factory.annotation.Value("${app.gemini.narrative-thinking-budget:2000}") int thinkingBudget,
                                   @org.springframework.beans.factory.annotation.Value("${app.gemini.narrative-thinking-budget-simple:512}") int simpleThinkingBudget,
                                   @org.springframework.beans.factory.annotation.Value("${app.gemini.narrative-thinking-level:low}") String thinkingLevel) {
        this(data, prompts, gateway, strictCacheKey, true, thinkingBudget, simpleThinkingBudget, thinkingLevel);
    }

    private GeminiConfigService(GameData data, PromptService prompts, GeminiGateway gateway, boolean strictCacheKey,
                                    boolean stageSeparated, int thinkingBudget, int simpleThinkingBudget, String thinkingLevel) {
        this.data = data;
        this.prompts = prompts;
        this.gateway = gateway;
        this.strictCacheKey = strictCacheKey;
        this.stageSeparated = stageSeparated;
        this.thinkingBudget = thinkingBudget;
        this.simpleThinkingBudget = simpleThinkingBudget;
        this.thinkingLevel = thinkingLevel;
    }

    /**
     * [1-1] 띵킹을 예산(최대 토큰 수)으로 지정하는 모델인지 판정
     *
     * 2.5 계열은 thinkingBudget, 3 계열은 thinkingLevel 을 쓴다. 원본 동작(녹화 기준)에서는 항상 thinkingLevel.
     */
    private boolean usesThinkingBudget(String model) {
        if (!stageSeparated) return false;
        String bare = model.replaceFirst(Pattern.quote("models/"), "");
        return !bare.startsWith("gemini-3");
    }

    /** [1-2] 지침 내용의 짧은 해시 (SHA-256 앞 8자리, 캐시 키용) */
    private static String contentTag(String instruction) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(instruction.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** [1] 플래그 활성 판정 (JS truthy) */
    private static boolean on(JsonNode flag) { return truthy(flag); }

    private record CacheRef(String name, String hash) {}

    /**
     * [2] 컨텍스트 캐시 확보 (재사용, 탐색, 신규 생성 순)
     *
     * 현재 캐시 이름과 해시가 일치하면 TTL 만 갱신, 아니면 해시 표시명과 모델이 같은 캐시를 탐색, 없으면 신규 생성.
     * 해시(캐시 키)에는 지침 내용과 모델 이름이 들어 있어서 둘 중 하나라도 바뀌면 이전 캐시를 다시 쓰지 않는다.
     * 모든 단계 실패는 경고만 남기고 빈 CacheRef 로 캐시 없이 진행한다.
     *
     * @param narrative true 면 서사용, false 면 상태용 캐시
     */
    private CacheRef getOrCreateCache(boolean narrative, JsonNode profile, JsonNode currentName, JsonNode currentHashNode,
                                      JsonNode easter, JsonNode rowan, List<String> seen) {
        String label = narrative ? "narrative" : "status";
        String model = narrative ? data.narrativeModel() : data.statusModel();
        String currentHash = GeminiText.generateCacheHash(profile, easter, rowan, seen, strictCacheKey);
        // 서사와 상태 캐시는 내용이 다르므로 표시명을 구분한다 (두 단계가 같은 모델을 쓰면 해시만으로는 서로의 캐시를 집어 간다)
        // 서비스 동작: 캐시 키에 지침 내용의 해시를 함께 넣는다. 지침 문구를 고치거나 구성이 바뀌면 키가 저절로 달라져, 이전 내용으로 만든 캐시를
        // 새 요청과 진행 중인 게임이 다시 쓰지 않는다 (키 버전을 손으로 올릴 필요가 없다). 키가 모르는 입력이 지침을 바꿔도 서로 다른 캐시가 된다.
        String instruction = narrative
                ? prompts.staticNarrativePrompt(profile, on(easter), on(rowan), seen)
                : prompts.statusSystemPrompt(profile, on(easter), on(rowan), seen);
        // 모델 이름도 태그에 넣는다: 캐시는 만든 모델로만 호출할 수 있어서, 모델을 바꾸면 진행 중인 게임이 옛 모델의 캐시를 재사용하다 실패하는 것을 막는다
        String cacheKey = stageSeparated ? contentTag(model + "\n" + instruction) + "_" + currentHash : currentHash;
        String displayName = stageSeparated ? label + "_" + cacheKey : currentHash;

        if (truthy(currentName) && strictEq(currentHashNode, cacheKey)) {
            try {
                gateway.updateCacheTtl(str(currentName), TTL);
                return new CacheRef(str(currentName), cacheKey);
            } catch (RuntimeException e) {
                log.warn("Fast path {} cache reuse failed, falling back to discovery...", label, e);
            }
        }

        try {
            String bare = model.replaceFirst(Pattern.quote("models/"), "");
            for (GeminiGateway.CacheInfo cache : gateway.listCaches()) {
                if (displayName.equals(cache.displayName()) && bare.equals(modelNameOf(cache.model()))) {
                    gateway.updateCacheTtl(cache.name(), TTL);
                    return new CacheRef(cache.name(), cacheKey);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Error during {} cache discovery", label, e);
        }

        try {
            GeminiGateway.CacheInfo cache = gateway.createCache(model, displayName, instruction, TTL);
            return new CacheRef(cache.name(), cacheKey);
        } catch (RuntimeException e) {
            log.warn("Failed to create {} cache, falling back to no-cache: {}", label, e.getMessage());
            return new CacheRef("", "");
        }
    }

    /**
     * [2-1] 캐시가 가리키는 모델 이름의 마지막 부분 (models/ 접두어 제거)
     *
     * 부분 문자열 비교로는 gemini-3.5-flash 가 gemini-3.5-flash-lite 의 캐시에도 맞아 버리므로 이름 전체를 비교한다.
     */
    private static String modelNameOf(String model) {
        if (model == null) return "";
        int i = model.lastIndexOf("models/");
        return i < 0 ? model : model.substring(i + "models/".length());
    }

    /** [3] 안전 필터 설정 (모든 카테고리 BLOCK_NONE) */
    private static ArrayNode safetySettings() {
        ArrayNode a = F.arrayNode();
        for (String cat : List.of("HARM_CATEGORY_HATE_SPEECH", "HARM_CATEGORY_DANGEROUS_CONTENT", "HARM_CATEGORY_SEXUALLY_EXPLICIT", "HARM_CATEGORY_HARASSMENT")) {
            ObjectNode s = obj();
            s.put("category", cat);
            s.put("threshold", "BLOCK_NONE");
            a.add(s);
        }
        return a;
    }

    
    /**
     * [4] 1단계(서사) 생성 설정 구성
     *
     * 단순 메시지는 사고 수준 low, 그 외 medium. 캐시가 있으면 cachedContent, 없으면 systemInstruction 으로 프롬프트 직접 전달.
     */
    public Result narrative(JsonNode profile, JsonNode curName, JsonNode curHash, JsonNode easter, JsonNode rowan, List<String> seen, JsonNode message) {
        CacheRef cache = getOrCreateCache(true, profile, curName, curHash, easter, rowan, seen);

        boolean simple = truthy(message) && message.isString() && GeminiText.isSimpleMessage(message.stringValue());
        String level = simple ? "low" : thinkingLevel;

        ObjectNode config = obj();
        config.put("temperature", 1);
        config.put("topP", 0.95);
        config.put("maxOutputTokens", 16384);
        ObjectNode thinking = config.putObject("thinkingConfig");
        thinking.put("includeThoughts", true);
        if (usesThinkingBudget(data.narrativeModel())) thinking.put("thinkingBudget", simple ? simpleThinkingBudget : thinkingBudget);
        else thinking.put("thinkingLevel", level);
        config.set("safetySettings", safetySettings());

        if (!cache.name().isEmpty()) config.put("cachedContent", cache.name());
        else config.put("systemInstruction", prompts.staticNarrativePrompt(profile, on(easter), on(rowan), seen));
        return new Result(config, cache.name(), cache.hash());
    }

    private static final ObjectNode STATUS_SCHEMA = parseJson("""
            {"type":"OBJECT","properties":{
              "thinking":{"type":"STRING"},"tier":{"type":"NUMBER"},"vitality":{"type":"NUMBER"},"neuralStability":{"type":"NUMBER"},
              "injuries":{"type":"STRING"},"threatLevel":{"type":"STRING"},"survivalChance":{"type":"NUMBER"},"cyberware":{"type":"STRING"},
              "npcs":{"type":"ARRAY","items":{"type":"OBJECT","properties":{
                "name":{"type":"STRING"},"age":{"type":"STRING"},"gender":{"type":"STRING"},"tier":{"type":"STRING"},
                "specialty":{"type":"STRING"},"status":{"type":"STRING"},"action":{"type":"STRING"},"id":{"type":"STRING"}},
                "required":["name","age","gender","tier","specialty","status","action"]}},
              "relationships":{"type":"ARRAY","items":{"type":"OBJECT","properties":{
                "targetId":{"type":"STRING"},"targetName":{"type":"STRING"},"affinity":{"type":"NUMBER"}},
                "required":["targetId","targetName","affinity"]}},
              "narrativeLog":{"type":"ARRAY","items":{"type":"STRING"}},
              "npcMemory":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"name":{"type":"STRING"},"memory":{"type":"STRING"}},"required":["name","memory"]}}},
              "required":["tier","vitality","neuralStability","injuries","threatLevel","survivalChance","cyberware","npcs","relationships"]}""");

    private static final ObjectNode CHARACTER_SCHEMA = parseJson("""
            {"type":"OBJECT","properties":{
              "name":{"type":"STRING"},"title":{"type":"STRING"},"age":{"type":"STRING"},"gender":{"type":"STRING"},"tier":{"type":"STRING"},
              "origin":{"type":"STRING"},"job":{"type":"STRING"},"relation":{"type":"STRING"},"appearance":{"type":"STRING"},
              "gear":{"type":"STRING"},"personality":{"type":"STRING"},"background":{"type":"STRING"}},
              "required":["name","title","age","gender","tier","origin","job","relation","appearance","gear","personality","background"]}""");

    /** [5] 스키마 JSON 문자열 파싱 */
    private static ObjectNode parseJson(String json) { return (ObjectNode) MAPPER.readTree(json); }

    /**
     * [6] 2단계(상태 JSON) 생성 설정 구성
     *
     * 구조화 출력(STATUS_SCHEMA) 사용. 캐시 처리는 서사 단계와 동일.
     */
    public Result status(JsonNode profile, JsonNode curName, JsonNode curHash, JsonNode easter, JsonNode rowan, List<String> seen) {
        CacheRef cache = getOrCreateCache(false, profile, curName, curHash, easter, rowan, seen);

        ObjectNode config = obj();
        config.put("temperature", 0.7);
        config.put("topP", 0.95);
        config.put("maxOutputTokens", 8192);
        config.put("responseMimeType", "application/json");
        config.set("responseSchema", STATUS_SCHEMA.deepCopy());
        config.set("safetySettings", safetySettings());

        if (!cache.name().isEmpty()) config.put("cachedContent", cache.name());
        else config.put("systemInstruction", prompts.statusSystemPrompt(profile, on(easter), on(rowan), seen));
        return new Result(config, cache.name(), cache.hash());
    }

    /** [7] 캐릭터 시트 구조화 출력 설정 구성 (CHARACTER_SCHEMA) */
    public ObjectNode characterSheet() {
        ObjectNode config = obj();
        config.put("responseMimeType", "application/json");
        config.set("responseSchema", CHARACTER_SCHEMA.deepCopy());
        return config;
    }
}
