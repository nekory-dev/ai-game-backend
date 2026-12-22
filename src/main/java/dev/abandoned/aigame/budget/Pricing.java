package dev.abandoned.aigame.budget;

import dev.abandoned.aigame.config.AppProperties;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 모델 호출 비용 추정. 단가표(app.budget.models)와 환율로 환산하며, 개발자 모니터(DevTurnMonitor)와 같은 식을 쓴다.
 * 개발자 모니터와 달리 서버 값은 한도 판정에 쓰이므로 단가표에 없는 모델은 가장 비싼 단가로 계산한다.
 */
@Component
public class Pricing {

    /** 사용량 토큰 수 (입력은 캐시 적중분 포함 총량). */
    public record Tokens(int prompt, int cached, int output, int thought) {
        public boolean isEmpty() { return prompt == 0 && cached == 0 && output == 0 && thought == 0; }
    }

    private static final AppProperties.ModelPrice FALLBACK = price("", 1.00, 10.00, 0.10);

    private final AppProperties.Budget budget;

    public Pricing(AppProperties props) {
        this.budget = props.getBudget();
    }

    private static AppProperties.ModelPrice price(String name, double in, double out, double cache) {
        AppProperties.ModelPrice p = new AppProperties.ModelPrice();
        p.setName(name);
        p.setInput(in);
        p.setOutput(out);
        p.setCache(cache);
        return p;
    }

    /**
     * [1] 모델 응답의 usage 객체에서 토큰 수 추출
     *
     * @param usage promptTokenCount, candidatesTokenCount, thoughtTokenCount, cachedContentTokenCount 를 가진 객체
     * @return 토큰 수 (객체가 아니면 모두 0)
     */
    public static Tokens tokensOf(JsonNode usage) {
        if (usage == null || !usage.isObject()) return new Tokens(0, 0, 0, 0);
        return new Tokens(usage.path("promptTokenCount").asInt(0), usage.path("cachedContentTokenCount").asInt(0),
                usage.path("candidatesTokenCount").asInt(0), usage.path("thoughtTokenCount").asInt(0));
    }

    /**
     * [2] 모델 호출 1회의 추정 비용 계산
     *
     * 캐시 적중 토큰은 입력에서 빼고 캐시 단가를 적용하며, 출력은 사고 토큰을 합산한다.
     *
     * @return 마이크로 USD (단가가 USD/100만 토큰이므로 토큰 수 x 단가가 그대로 마이크로 USD)
     */
    public long costMicroUsd(String model, Tokens t) {
        AppProperties.ModelPrice p = priceOf(model);
        long fresh = Math.max(0, t.prompt() - t.cached());
        double micro = fresh * p.getInput() + (double) t.cached() * p.getCache() + (double) (t.output() + t.thought()) * p.getOutput();
        return Math.round(micro);
    }

    /**
     * [2-1] 캐시 적중으로 아낀 비용 계산 (캐시 토큰을 일반 입력 단가로 냈을 때와의 차이)
     *
     * @return 마이크로 USD
     */
    public long cacheSavedMicroUsd(String model, Tokens t) {
        AppProperties.ModelPrice p = priceOf(model);
        return Math.round((double) t.cached() * (p.getInput() - p.getCache()));
    }

    /**
     * [3] 모델의 단가 조회
     *
     * @return 단가표의 해당 모델, 없으면 단가표 중 가장 비싼 단가 (단가표가 비어 있으면 내장 기본값)
     */
    AppProperties.ModelPrice priceOf(String model) {
        List<AppProperties.ModelPrice> models = budget.getModels();
        for (AppProperties.ModelPrice p : models) if (p.getName().equals(model)) return p;
        return models.stream().max(Comparator.comparingDouble(p -> p.getInput() + p.getOutput())).orElse(FALLBACK);
    }

    /**
     * [4] 원화 한도를 마이크로 USD 로 환산
     */
    public long krwToMicroUsd(long krw) {
        return Math.round(krw / budget.getUsdKrwRate() * 1_000_000d);
    }

    /**
     * [5-1] 마이크로 USD 를 원화로 환산 (개발자 모니터 표시용, 소수점 첫째 자리까지)
     */
    public double microUsdToKrwTenths(long microUsd) {
        return Math.round(microUsd / 1_000_000d * budget.getUsdKrwRate() * 10d) / 10d;
    }

    /**
     * [5] 마이크로 USD 를 원화로 환산 (표시용, 소수점 이하 반올림)
     */
    public long microUsdToKrw(long microUsd) {
        return Math.round(microUsd / 1_000_000d * budget.getUsdKrwRate());
    }
}
