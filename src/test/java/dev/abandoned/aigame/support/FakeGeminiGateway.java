package dev.abandoned.aigame.support;

import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.userkey.CallerKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 테스트용 프로그래밍 가능한 모델: 응답 텍스트를 큐에 넣고, 이후 받은 요청을 calls() 로 검증.
 * 큐가 비어 있으면 "스텁 응답" 반환. 외부(Google) 호출 없음.
 */
public class FakeGeminiGateway implements GeminiGateway {

    /** generateContent 호출 1건의 기록. */
    public record Call(String model, ArrayNode contents, ObjectNode config) {}

    private final Deque<Function<Call, Response>> answers = new ArrayDeque<>();
    private final List<Call> calls = new ArrayList<>();
    private final List<String> embedded = new ArrayList<>();
    private final List<String> generateKeys = new ArrayList<>();   // 호출 시점의 이용자 키 문맥 (서비스 키 문맥이면 null)
    private final List<String> embedKeys = new ArrayList<>();
    private final List<String> cacheKeys = new ArrayList<>();
    private final List<String> systemInstructions = new ArrayList<>();   // 캐시로 만든 시스템 지침 원문 (서사, 상태 패스)
    private boolean foreignCachesMissing = false;   // true 면 이용자 키 문맥에서는 서비스 키로 만든 캐시를 찾지 못한 것처럼 동작 (다른 구글 프로젝트)
    private Integer fixedCount = null;
    private boolean countFails = false;
    private int countCalls = 0;

    /** [1] 응답 큐와 호출 기록, 임베딩 기록 초기화 */
    public void reset() {
        answers.clear();
        calls.clear();
        embedded.clear();
        generateKeys.clear();
        embedKeys.clear();
        cacheKeys.clear();
        systemInstructions.clear();
        foreignCachesMissing = false;
        fixedCount = null;
        countFails = false;
        countCalls = 0;
    }

    /** [2] 다음 generateContent 호출이 이 텍스트로 응답하도록 큐에 추가 */
    public void answer(String text) {
        answers.add(call -> new Response(true, true, List.of(new ResponsePart(text, false)), new Usage(10, 20, 30, 5)));
    }

    /** [3] 다음 generateContent 호출이 생각 파트(thought)와 본문 텍스트 순으로 응답하도록 큐에 추가 */
    public void answerThinking(String thought, String text) {
        answers.add(call -> new Response(true, true, List.of(new ResponsePart(thought, true), new ResponsePart(text, false)), new Usage(10, 20, 30, 5)));
    }

    /** [4] 다음 generateContent 호출을 이 함수가 처리하도록 큐에 추가 (동시 요청 테스트용으로 블로킹 가능) */
    public void answerWith(Function<Call, Response> answer) { answers.add(answer); }

    /** [5] 본문 텍스트 1개짜리 정상 응답 생성 */
    public static Response text(String text) {
        return new Response(true, true, List.of(new ResponsePart(text, false)), new Usage(10, 20, 30, 5));
    }

    /** [6] 다음 generateContent 호출이 Gemini API 오류(GeminiApiException)로 실패하도록 큐에 추가 */
    public void fail(int status, String message) {
        answers.add(call -> { throw new dev.abandoned.aigame.gemini.exception.GeminiApiException(status, message); });
    }

    /** [1-1] countTokens 가 항상 이 값을 돌려주도록 설정 (미설정이면 글자 수 기준 추정) */
    public void countTokensReturns(int tokens) { fixedCount = tokens; }

    /** [1-2] countTokens 가 계산 실패(null)를 돌려주도록 설정 */
    public void countTokensFails() { countFails = true; }

    public int countTokensCalls() { return countCalls; }

    /** 이용자 키 문맥에서 기존 캐시 이름으로 TTL 갱신이 실패하게 설정 (실제로는 다른 프로젝트의 캐시라 찾을 수 없음) */
    public synchronized void foreignCachesMissing(boolean missing) { foreignCachesMissing = missing; }

    public List<Call> calls() { return calls; }
    public List<String> embedded() { return embedded; }
    /** generateContent 호출마다 그때의 이용자 키 문맥 (null 이면 서비스 키) */
    public synchronized List<String> generateKeys() { return new ArrayList<>(generateKeys); }
    public synchronized List<String> embedKeys() { return new ArrayList<>(embedKeys); }
    /** 캐시 생성 호출마다 그때의 이용자 키 문맥 */
    public synchronized List<String> systemInstructions() { return new ArrayList<>(systemInstructions); }
    public synchronized List<String> cacheKeys() { return new ArrayList<>(cacheKeys); }

    /** [7] 호출 기록 후 큐의 다음 응답 반환, 큐가 비면 기본 스텁 응답 */
    @Override
    public synchronized Response generateContent(String model, ArrayNode contents, ObjectNode config) {
        Call call = new Call(model, contents, config);
        calls.add(call);
        generateKeys.add(CallerKey.current());
        Function<Call, Response> next = answers.poll();
        if (next != null) return next.apply(call);
        return new Response(true, true, List.of(new ResponsePart("스텁 응답", false)), new Usage(1, 2, 3, 0));
    }

    /** [8] 모델 이름이 들어간 가짜 캐시 정보 반환 */
    @Override public synchronized CacheInfo createCache(String model, String displayName, String systemInstruction, String ttl) {
        cacheKeys.add(CallerKey.current());
        systemInstructions.add(systemInstruction);
        return new CacheInfo("cachedContents/fake-" + model, displayName, model);
    }
    @Override public synchronized void updateCacheTtl(String name, String ttl) {
        if (foreignCachesMissing && CallerKey.isUser()) throw new dev.abandoned.aigame.gemini.exception.GeminiApiException(404, "cached content not found");
    }
    @Override public List<CacheInfo> listCaches() { return List.of(); }
    @Override public JsonNode listCachesRaw() { return JsonNodeFactory.instance.arrayNode(); }
    /** [9] 임베딩 기록 후 "열쇠" 포함 텍스트는 한 방향, 나머지는 다른 방향 벡터 반환 (검색에서 구분 가능하도록) */
    @Override public synchronized List<Double> embed(String model, String text) {
        embedded.add(text);
        embedKeys.add(CallerKey.current());
        return text.contains("열쇠") ? List.of(1.0, 0.0, 0.0) : List.of(0.0, 1.0, 0.0);
    }

    /** [10] 토큰 계산: 실패 설정이면 null, 고정값이 있으면 그 값, 없으면 글자 수 기준 추정 */
    @Override public synchronized Integer countTokens(String model, ArrayNode contents, String systemInstruction) {
        countCalls++;
        if (countFails) return null;
        if (fixedCount != null) return fixedCount;
        int chars = systemInstruction == null ? 0 : systemInstruction.length();
        for (JsonNode c : contents) for (JsonNode p : c.path("parts")) chars += p.path("text").asString("").length();
        return Math.max(1, chars / 2);
    }
}
