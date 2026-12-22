package dev.abandoned.aigame.budget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.config.AppProperties;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 단가표 기반 비용 추정과 원화 환산 검증. 개발자 모니터(DevTurnMonitor)와 같은 식을 쓰는지 확인. */
class PricingTest {

    private static AppProperties.ModelPrice price(String name, double in, double out, double cache) {
        var p = new AppProperties.ModelPrice();
        p.setName(name);
        p.setInput(in);
        p.setOutput(out);
        p.setCache(cache);
        return p;
    }

    private static Pricing pricing(List<AppProperties.ModelPrice> models) {
        var props = new AppProperties();
        props.getBudget().setModels(models);
        return new Pricing(props);
    }

    private final Pricing pricing = pricing(List.of(price("cheap", 0.30, 2.50, 0.03), price("dear", 0.50, 3.00, 0.05)));

    /** [1] 캐시 적중 토큰은 입력에서 빼고 캐시 단가로, 출력은 사고 토큰을 합쳐 계산 */
    @Test
    void cachedTokensAreCheaperAndThoughtCountsAsOutput() {
        // 신규 입력 5,000 x 0.50 + 캐시 25,000 x 0.05 + (출력 1,500 + 사고 2,000) x 3.00 = 2,500 + 1,250 + 10,500
        assertThat(pricing.costMicroUsd("dear", new Pricing.Tokens(30_000, 25_000, 1_500, 2_000))).isEqualTo(14_250);
    }

    /** [2] 단가표에 없는 모델은 가장 비싼 단가로 계산 (과소 집계 방지) */
    @Test
    void anUnknownModelIsChargedAtTheDearestRate() {
        var t = new Pricing.Tokens(1_000, 0, 1_000, 0);
        assertThat(pricing.costMicroUsd("someday-model", t)).isEqualTo(pricing.costMicroUsd("dear", t)).isGreaterThan(pricing.costMicroUsd("cheap", t));
    }

    /** [3] 단가표가 비어 있어도 내장 기본 단가로 0 이 되지 않음 */
    @Test
    void anEmptyPriceListStillChargesSomething() {
        assertThat(pricing(List.of()).costMicroUsd("x", new Pricing.Tokens(1_000, 0, 1_000, 0))).isPositive();
    }

    /** [4] 캐시 토큰이 입력 총량보다 많아도 신규 입력은 음수가 되지 않음 */
    @Test
    void freshInputNeverGoesNegative() {
        assertThat(pricing.costMicroUsd("dear", new Pricing.Tokens(10, 50, 0, 0))).isEqualTo(Math.round(50 * 0.05));
    }

    /** [5] usage 객체에서 토큰 추출, 객체가 아니면 전부 0 */
    @Test
    void tokensAreReadFromTheUsageObject() throws Exception {
        var json = JsonMapper.builder().build();
        var t = Pricing.tokensOf(json.readTree("{\"promptTokenCount\":10,\"cachedContentTokenCount\":4,\"candidatesTokenCount\":20,\"thoughtTokenCount\":7}"));
        assertThat(t).isEqualTo(new Pricing.Tokens(10, 4, 20, 7));
        assertThat(Pricing.tokensOf(json.readTree("[]")).isEmpty()).isTrue();
        assertThat(Pricing.tokensOf(null).isEmpty()).isTrue();
    }

    /** [6] 원화와 마이크로 USD 환산 (환율 1380 기본) */
    @Test
    void wonAndMicroDollarsConvertBothWays() {
        assertThat(pricing.krwToMicroUsd(150)).isEqualTo(108_696);
        assertThat(pricing.microUsdToKrw(108_696)).isEqualTo(150);
    }
}
