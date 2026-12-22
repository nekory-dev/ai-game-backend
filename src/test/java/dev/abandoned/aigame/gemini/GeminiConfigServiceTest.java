package dev.abandoned.aigame.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.PromptService;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.gemini.service.GeminiConfigService;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;

/** 서사 모델 설정 검증: 3 계열은 thinkingLevel, 2.5 계열은 thinkingBudget 으로 띵킹을 지정하고, 서사와 상태 캐시는 같은 모델이어도 서로 섞이지 않는다. */
class GeminiConfigServiceTest {

    private static final GameData DATA = new ClasspathGameData();
    /** 서사와 상태 모델이 모두 2.5 인 경우(띵킹 예산, 같은 모델 캐시 충돌 검증용 가짜 설정) */
    private static final GameData DATA_25 = new ClasspathGameData() {
        @Override public String narrativeModel() { return "gemini-2.5-flash"; }
        @Override public String statusModel() { return "gemini-2.5-flash"; }   // 서사와 같은 모델(캐시 충돌 검증용)
    };
    private static final JsonNode PROFILE = JsonMapper.builder().build().readTree("{\"name\":\"Alex\",\"age\":\"22\",\"gender\":\"남성\"}");

    /** 만든 캐시를 기억하고 목록으로 돌려주는 가짜 게이트웨이 */
    private static class CachingGateway extends FakeGeminiGateway {
        final List<GeminiGateway.CacheInfo> created = new ArrayList<>();

        @Override
        public CacheInfo createCache(String model, String displayName, String systemInstruction, String ttl) {
            CacheInfo info = new CacheInfo("cachedContents/" + displayName, displayName, "models/" + model);
            created.add(info);
            return info;
        }

        @Override
        public List<CacheInfo> listCaches() { return created; }
    }

    private static GeminiConfigService service(GameData data, CachingGateway gateway, String level) {
        return new GeminiConfigService(data, new PromptService(data), gateway, true, 2000, 512, level);
    }

    /** [0] 서사 모델이 3 계열이면 띵킹을 thinkingLevel 로 지정: 일반 메시지는 설정값(기본 low), 단순 메시지는 항상 low, 예산은 보내지 않는다 */
    @Test
    void theDefaultNarrativeModelThinksByLevel() {
        assertThat(DATA.narrativeModel()).startsWith("gemini-3");   // 3 계열 (현재 gemini-3.5-flash-lite)
        var none = NullNode.getInstance();
        JsonNode story = JsonMapper.builder().build().valueToTree("문을 연다고 말한다 그리고 걸어간다");
        var low = service(DATA, new CachingGateway(), "low").narrative(PROFILE, none, none, none, none, List.of(), story);
        var medium = service(DATA, new CachingGateway(), "medium").narrative(PROFILE, none, none, none, none, List.of(), story);
        var simple = service(DATA, new CachingGateway(), "medium").narrative(PROFILE, none, none, none, none, List.of(), JsonMapper.builder().build().valueToTree("안녕"));
        assertThat(low.config().get("thinkingConfig").get("thinkingLevel").asString()).isEqualTo("low");
        assertThat(medium.config().get("thinkingConfig").get("thinkingLevel").asString()).isEqualTo("medium");
        assertThat(simple.config().get("thinkingConfig").get("thinkingLevel").asString()).isEqualTo("low");
        assertThat(low.config().get("thinkingConfig").has("thinkingBudget")).isFalse();
    }

    /** [1] 서사 모델은 2.5 라 띵킹을 thinkingBudget(일반 2000, 단순 메시지 512)으로 지정하고 thinkingLevel 은 보내지 않는다 */
    @Test
    void theNarrativeModelThinksWithABudget() {
        var configs = service(DATA_25, new CachingGateway(), "low");
        var normal = configs.narrative(PROFILE, NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), List.of(), JsonMapper.builder().build().valueToTree("문을 연다고 말한다 그리고 걸어간다"));
        var simple = configs.narrative(PROFILE, NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), List.of(), JsonMapper.builder().build().valueToTree("안녕"));
        assertThat(normal.config().get("thinkingConfig").get("thinkingBudget").asInt()).isEqualTo(2000);
        assertThat(simple.config().get("thinkingConfig").get("thinkingBudget").asInt()).isEqualTo(512);
        assertThat(normal.config().get("thinkingConfig").has("thinkingLevel")).isFalse();
        assertThat(normal.config().get("thinkingConfig").get("includeThoughts").asBoolean()).isTrue();
    }

    /** [2] 서사와 상태가 같은 모델이어도 캐시 표시명이 달라 서로의 캐시를 재사용하지 않는다 */
    @Test
    void narrativeAndStatusCachesNeverCollideEvenOnTheSameModel() {
        var gateway = new CachingGateway();
        var configs = service(DATA_25, gateway, "low");
        assertThat(DATA_25.narrativeModel()).isEqualTo(DATA_25.statusModel());   // 충돌이 생길 수 있는 조건

        var status = configs.status(PROFILE, NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), List.of());
        var narrative = configs.narrative(PROFILE, NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), List.of(), JsonMapper.builder().build().valueToTree("문을 연다"));

        assertThat(gateway.created).hasSize(2);                           // 상태 캐시가 있어도 서사 캐시는 새로 만든다
        assertThat(status.cacheName()).matches("cachedContents/status_[0-9a-f]{8}_hash_.*");
        assertThat(narrative.cacheName()).matches("cachedContents/narrative_[0-9a-f]{8}_hash_.*");
        assertThat(status.cacheHash()).endsWith(narrative.cacheHash().substring(narrative.cacheHash().indexOf("hash_")));   // 기본 해시 값은 그대로, 앞에 지침 내용 태그만 붙는다

        // 같은 단계를 다시 요청하면 자기 단계의 캐시만 재사용
        var again = configs.narrative(PROFILE, NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), List.of(), JsonMapper.builder().build().valueToTree("문을 연다"));
        assertThat(again.cacheName()).isEqualTo(narrative.cacheName());
        assertThat(gateway.created).hasSize(2);
    }

    /** [3] 이전 구성(내용 태그 없음)의 캐시 이름과 해시를 가진 게임은 그 캐시를 다시 쓰지 않고 새 구성의 캐시를 만든다 */
    @Test
    void aCacheFromAnOlderLayoutIsNeverReused() {
        var gateway = new CachingGateway();
        var configs = service(DATA_25, gateway, "low");
        var first = configs.narrative(PROFILE, NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), NullNode.getInstance(), List.of(), JsonMapper.builder().build().valueToTree("문을 연다"));
        String legacyHash = first.cacheHash().substring(first.cacheHash().indexOf("hash_"));   // 이전 구성에서 저장된 해시 (태그 없음)
        var again = configs.narrative(PROFILE, JsonMapper.builder().build().valueToTree("cachedContents/old-cache"),
                JsonMapper.builder().build().valueToTree(legacyHash), NullNode.getInstance(), NullNode.getInstance(), List.of(), JsonMapper.builder().build().valueToTree("문을 연다"));
        assertThat(again.cacheName()).isEqualTo(first.cacheName());            // 옛 캐시가 아니라 새 구성의 캐시 (탐색으로 찾음)
        assertThat(again.cacheName()).doesNotContain("old-cache");
        assertThat(gateway.created).hasSize(1);
    }

    /** [4] 지침 문구가 바뀌면(같은 입력이어도) 캐시 키가 달라져 이전 내용의 캐시를 재사용하지 않는다 */
    @Test
    void editingTheInstructionTextCreatesANewCache() {
        var gateway = new CachingGateway();
        var none = NullNode.getInstance();
        var story = JsonMapper.builder().build().valueToTree("문을 연다");
        var before = new GeminiConfigService(DATA_25, new PromptService(DATA_25, false), gateway, true, 2000, 512, "low")
                .narrative(PROFILE, none, none, none, none, List.of(), story);
        var after = new GeminiConfigService(DATA_25, new PromptService(DATA_25, true), gateway, true, 2000, 512, "low")
                .narrative(PROFILE, none, none, none, none, List.of(), story);
        assertThat(after.cacheName()).isNotEqualTo(before.cacheName());       // 같은 이름 해시여도 지침 내용이 다르면 다른 캐시
        assertThat(gateway.created).hasSize(2);
    }

    /** [4] 표시명이 같아도 모델 이름이 부분 문자열로만 겹치는 캐시(gemini-3.5-flash-lite)는 gemini-3.5-flash 의 캐시로 재사용하지 않는다 */
    @Test
    void aCacheOfTheLiteModelIsNotMatchedToTheFullModel() {
        var gateway = new CachingGateway();
        GameData fullModel = new ClasspathGameData() {
            @Override public String narrativeModel() { return "gemini-3.5-flash"; }
        };
        var configs = service(fullModel, gateway, "low");
        var none = NullNode.getInstance();
        JsonNode story = JsonMapper.builder().build().valueToTree("문을 연다");
        configs.narrative(PROFILE, none, none, none, none, List.of(), story);
        assertThat(gateway.created).hasSize(1);
        var made = gateway.created.get(0);
        gateway.created.set(0, new GeminiGateway.CacheInfo(made.name(), made.displayName(), "models/gemini-3.5-flash-lite"));

        configs.narrative(PROFILE, none, none, none, none, List.of(), story);   // 이름을 모르는 채로 탐색
        assertThat(gateway.created).hasSize(2);                                   // 다른 모델의 캐시를 쓰지 않고 새로 만든다
        assertThat(gateway.created.get(1).model()).isEqualTo("models/gemini-3.5-flash");
    }

    /** [5] 모델이 바뀌면 같은 지침이어도 캐시 키가 달라져, 저장돼 있던 옛 모델의 캐시를 재사용하지 않고 새로 만든다 */
    @Test
    void aStoredCacheOfAnotherModelIsNeverReused() {
        var gateway = new CachingGateway();
        GameData oldModel = new ClasspathGameData() {
            @Override public String narrativeModel() { return "gemini-3.5-flash"; }
        };
        var none = NullNode.getInstance();
        JsonNode story = JsonMapper.builder().build().valueToTree("문을 연다");
        var before = service(oldModel, gateway, "low").narrative(PROFILE, none, none, none, none, List.of(), story);
        assertThat(gateway.created).hasSize(1);

        // 게임이 저장해 둔 이름과 해시를 그대로 들고 와도, 모델이 달라졌으니 새 캐시를 만든다
        var after = service(DATA, gateway, "low").narrative(PROFILE, JsonMapper.builder().build().valueToTree(before.cacheName()),
                JsonMapper.builder().build().valueToTree(before.cacheHash()), none, none, List.of(), story);
        assertThat(gateway.created).hasSize(2);
        assertThat(gateway.created.get(1).model()).isEqualTo("models/" + DATA.narrativeModel());
        assertThat(after.cacheHash()).isNotEqualTo(before.cacheHash());
        assertThat(after.cacheName()).isNotEqualTo(before.cacheName());
    }
}
