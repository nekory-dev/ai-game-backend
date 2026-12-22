package dev.abandoned.aigame.gemini.gateway;

import dev.abandoned.aigame.config.ApiKeyResolver;
import dev.abandoned.aigame.gemini.exception.GeminiApiException;
import dev.abandoned.aigame.userkey.CallerKey;
import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.types.CachedContent;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.ContentEmbedding;
import com.google.genai.types.CountTokensConfig;
import com.google.genai.types.CreateCachedContentConfig;
import com.google.genai.types.EmbedContentResponse;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.ListCachedContentsConfig;
import com.google.genai.types.Part;
import com.google.genai.types.UpdateCachedContentConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 공식 Google Gen AI Java SDK 기반 {@link GeminiGateway} 구현. */
@Component
public class GenAiGateway implements GeminiGateway {
    private static final Logger log = LoggerFactory.getLogger(GenAiGateway.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final String MISSING_KEY_MESSAGE = "API Key is missing or invalid. Please check your .env file (local) or Cloud Run Environment Variables (production) and ensure you have a valid key set.";

    private final ApiKeyResolver keys;
    private Client client;
    private String clientKey;

    public GenAiGateway(ApiKeyResolver keys) { this.keys = keys; }

    /**
     * [1] 현재 API 키 기준 SDK 클라이언트 조회
     *
     * 키가 바뀌면(예: Secret Manager 키 교체) 클라이언트를 다시 만든다.
     *
     * @throws RuntimeException API 키가 없거나 유효하지 않을 때 발생
     */
    private synchronized Client serverClient() {
        String key = keys.geminiKey().orElseThrow(() -> {
            log.error("CRITICAL ERROR: API Key is missing, invalid, or a placeholder!");
            return new RuntimeException(MISSING_KEY_MESSAGE);
        });
        if (client == null || !key.equals(clientKey)) {
            client = Client.builder().apiKey(key).build();
            clientKey = key;
        }
        return client;
    }

    /**
     * [1-1] 현재 호출 문맥의 키로 SDK 호출 실행
     *
     * 이용자 키 문맥이면 호출마다 클라이언트를 만들고 끝나면 닫는다 (평문 키를 필드에 보관하지 않음). 그 외에는 서비스 키 클라이언트를 재사용.
     * 지연 순회하는 결과(캐시 목록)도 fn 안에서 모두 읽어야 한다.
     */
    private <T> T withClient(Function<Client, T> fn) {
        String own = CallerKey.current();
        if (own == null) return fn.apply(serverClient());
        try (Client ownClient = Client.builder().apiKey(own).build()) {
            return fn.apply(ownClient);
        }
    }

    /**
     * [2] SDK 호출 실행 및 오류 변환
     *
     * @throws GeminiApiException SDK ApiException 을 상태 코드와 함께 변환
     */
    private static <T> T call(java.util.function.Supplier<T> fn) {
        try {
            return fn.get();
        } catch (ApiException e) {
            throw new GeminiApiException(e.code(), e.message() != null ? e.message() : e.getMessage(), e);
        }
    }

    /** [3] "300s" 형태 TTL 문자열의 Duration 변환 */
    private static Duration ttl(String ttl) { return Duration.ofSeconds(Long.parseLong(ttl.replace("s", ""))); }

    // ---------------------------------------------------------------- generate

    /**
     * [4] Node 코드 형식 설정 JSON의 SDK 설정 객체 변환
     *
     * 문자열 systemInstruction 은 Content 형태로 감싼다.
     *
     * @param config 생성 설정 JSON, null 이면 SDK 기본 설정
     */
    public static GenerateContentConfig toSdkConfig(ObjectNode config) {
        if (config == null) return GenerateContentConfig.builder().build();
        ObjectNode c = config.deepCopy();
        JsonNode si = c.get("systemInstruction");
        if (si != null && si.isString()) {
            ObjectNode content = JsonNodeFactory.instance.objectNode();
            content.putArray("parts").addObject().put("text", si.stringValue());
            c.set("systemInstruction", content);
        }
        return GenerateContentConfig.fromJson(c.toString());
    }

    /** [5] contents JSON 배열의 SDK Content 목록 변환 */
    public static List<Content> toSdkContents(ArrayNode contents) {
        List<Content> list = new ArrayList<>();
        for (JsonNode c : contents) list.add(Content.fromJson(c.toString()));
        return list;
    }

    /**
     * [6] 모델 호출 및 응답 요약 변환
     *
     * 후보/파트 유무를 구분해 담는다 (JS 원본의 undefined 접근 오류 재현용).
     */
    @Override
    public Response generateContent(String model, ArrayNode contents, ObjectNode config) {
        List<Content> sdkContents = toSdkContents(contents);
        GenerateContentConfig sdkConfig = toSdkConfig(config);
        long startedAt = System.nanoTime();
        GenerateContentResponse r = call(() -> withClient(c -> c.models.generateContent(model, sdkContents, sdkConfig)));
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

        boolean present = r.candidates().isPresent();
        boolean first = present && !r.candidates().get().isEmpty();
        List<Part> sdkParts = null;
        if (first) {
            Candidate cand = r.candidates().get().get(0);
            sdkParts = cand.content().flatMap(Content::parts).orElse(null);
        }
        List<GeminiGateway.ResponsePart> parts = null;
        if (sdkParts != null) {
            parts = new ArrayList<>();
            for (Part p : sdkParts) parts.add(new GeminiGateway.ResponsePart(p.text().orElse(null), p.thought().orElse(false)));
        }
        Usage usage = null;
        if (r.usageMetadata().isPresent()) {
            GenerateContentResponseUsageMetadata u = r.usageMetadata().get();
            usage = new Usage(u.promptTokenCount().orElse(null), u.candidatesTokenCount().orElse(null),
                    u.totalTokenCount().orElse(null), u.cachedContentTokenCount().orElse(null), elapsedMs);
            log.info("모델 호출 완료: model={} elapsedMs={} input={} cached={} output={} thoughts={}", model, elapsedMs,
                    u.promptTokenCount().orElse(null), u.cachedContentTokenCount().orElse(null), u.candidatesTokenCount().orElse(null),
                    u.thoughtsTokenCount().orElse(null));
        }
        logIfNoText(model, r, parts);
        return new Response(present, first, parts, usage);
    }

    /**
     * [6-1] 본문 텍스트가 없는 응답의 원인 기록 (안전 필터 차단, 토큰 소진, 사고만 출력 등을 구분하기 위함)
     *
     * 사고(thought) 파트를 뺀 텍스트가 없을 때만 종료 사유, 차단 사유, 사고 토큰 수를 경고로 남긴다. 본문은 기록하지 않는다.
     */
    private static void logIfNoText(String model, GenerateContentResponse r, List<GeminiGateway.ResponsePart> parts) {
        boolean hasText = parts != null && parts.stream().anyMatch(p -> !p.thought() && p.text() != null && !p.text().isBlank());
        if (hasText) return;
        String finish = r.candidates().filter(c -> !c.isEmpty()).map(c -> c.get(0).finishReason().map(Object::toString).orElse("-")).orElse("후보 없음");
        String blocked = r.promptFeedback().map(f -> f.blockReason().map(Object::toString).orElse("-")).orElse("-");
        String thoughts = r.usageMetadata().flatMap(u -> u.thoughtsTokenCount()).map(String::valueOf).orElse("-");
        String output = r.usageMetadata().flatMap(u -> u.candidatesTokenCount()).map(String::valueOf).orElse("-");
        log.warn("모델 응답에 본문 텍스트가 없음: model={} finishReason={} promptBlockReason={} thoughtTokens={} outputTokens={}",
                model, finish, blocked, thoughts, output);
    }

    // ---------------------------------------------------------------- caches

    /** [7] 시스템 지침 캐시 생성 */
    @Override
    public CacheInfo createCache(String model, String displayName, String systemInstruction, String ttl) {
        CreateCachedContentConfig cfg = CreateCachedContentConfig.builder()
                .displayName(displayName)
                .systemInstruction(Content.fromParts(Part.fromText(systemInstruction)))
                .ttl(ttl(ttl))
                .build();
        CachedContent c = call(() -> withClient(client -> client.caches.create(model, cfg)));
        return new CacheInfo(c.name().orElse(null), c.displayName().orElse(null), c.model().orElse(null));
    }

    /** [8] 캐시 TTL 갱신 */
    @Override
    public void updateCacheTtl(String name, String ttl) {
        UpdateCachedContentConfig cfg = UpdateCachedContentConfig.builder().ttl(ttl(ttl)).build();
        call(() -> withClient(c -> c.caches.update(name, cfg)));
    }

    /** [9] 캐시 목록 조회 (SDK 페이지 순회) */
    @Override
    public List<CacheInfo> listCaches() {
        return call(() -> withClient(client -> {
            List<CacheInfo> out = new ArrayList<>();
            for (CachedContent c : client.caches.list(ListCachedContentsConfig.builder().build())) {
                out.add(new CacheInfo(c.name().orElse(null), c.displayName().orElse(null), c.model().orElse(null)));
            }
            return out;
        }));
    }

    /** [10] 캐시 전체 원본 JSON 조회 */
    @Override
    public JsonNode listCachesRaw() {
        return call(() -> withClient(client -> {
            ArrayNode out = JsonNodeFactory.instance.arrayNode();
            for (CachedContent c : client.caches.list(ListCachedContentsConfig.builder().build())) out.add(JSON.readTree(c.toJson()));
            return out;
        }));
    }

    // ---------------------------------------------------------------- embeddings

    /**
     * [11] 텍스트 임베딩 생성
     *
     * JS 동작 재현 (임베딩이 없으면 원본의 TypeError 메시지와 동일한 예외).
     * Float 값은 문자열을 거쳐 Double 로 변환해 자릿수 확장 오차를 피한다.
     */
    @Override
    public List<Double> embed(String model, String text) {
        EmbedContentResponse r = call(() -> withClient(c -> c.models.embedContent(model, text, null)));
        ContentEmbedding e = r.embeddings().orElseThrow(() -> new RuntimeException("Cannot read properties of undefined (reading '0')")).get(0);
        List<Double> out = new ArrayList<>();
        for (Float f : e.values().orElseThrow(() -> new RuntimeException("Embedding has no values"))) out.add(Double.valueOf(f.toString()));
        return out;
    }

    /**
     * [12] 입력 토큰 수 계산 (SDK countTokens, 생성 비용 없음)
     *
     * 시스템 지침은 설정으로 전달하고, 실패하면 첫 사용자 콘텐츠 앞에 붙여 다시 계산한다. 둘 다 실패하면 null.
     */
    @Override
    public Integer countTokens(String model, ArrayNode contents, String systemInstruction) {
        List<Content> sdkContents = toSdkContents(contents);
        boolean hasSystem = systemInstruction != null && !systemInstruction.isEmpty();
        try {
            CountTokensConfig.Builder cfg = CountTokensConfig.builder();
            if (hasSystem) cfg.systemInstruction(Content.fromParts(Part.fromText(systemInstruction)));
            return call(() -> withClient(c -> c.models.countTokens(model, sdkContents, cfg.build()))).totalTokens().orElse(null);
        } catch (RuntimeException first) {
            if (!hasSystem) { log.warn("토큰 계산 실패: {}", first.getMessage()); return null; }
            try {
                List<Content> merged = new ArrayList<>();
                merged.add(Content.builder().role("user").parts(List.of(Part.fromText(systemInstruction))).build());
                merged.addAll(sdkContents);
                return call(() -> withClient(c -> c.models.countTokens(model, merged, CountTokensConfig.builder().build()))).totalTokens().orElse(null);
            } catch (RuntimeException second) {
                log.warn("토큰 계산 실패: {}", second.getMessage());
                return null;
            }
        }
    }
}
