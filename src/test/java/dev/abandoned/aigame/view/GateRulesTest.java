package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** GateRules 검증: 호감도 경계값, 마일스톤, 이스터에그, 플레이어 이름에 따른 공개 조건. */
class GateRulesTest {

    /** [1] Noa 호감도와 마일스톤을 가진 GateState 생성 (플레이어 Alex) */
    private static GateState state(double noaAffinity, String... milestones) {
        return new GateState("Alex", Map.of("noa", noaAffinity), Set.of(milestones), false, false, "salt");
    }

    /** [2] Noa 이름은 호감도 150 또는 NOA_NAME_REVEALED 마일스톤에서 공개 */
    @Test
    void noaNameOpensAt150OrWithTheMilestone() {
        assertThat(GateRules.noaNameUnlocked(state(149))).isFalse();
        assertThat(GateRules.noaNameUnlocked(state(150))).isTrue();
        assertThat(GateRules.noaNameUnlocked(state(0, "NOA_NAME_REVEALED"))).isTrue();
    }

    /** [3] 능력치 300, 성격과 외형 500, 직업과 장비 700, 출신 900, 전체 1000 각 경계에서 공개 */
    @Test
    void everyOtherNoaFieldOpensAtItsOwnBoundary() {
        assertThat(GateRules.noaStatsUnlocked(state(299))).isFalse();
        assertThat(GateRules.noaStatsUnlocked(state(300))).isTrue();
        assertThat(GateRules.noaPersonalityUnlocked(state(499))).isFalse();
        assertThat(GateRules.noaPersonalityUnlocked(state(500))).isTrue();
        assertThat(GateRules.noaPortraitUnlocked(state(499))).isFalse();
        assertThat(GateRules.noaPortraitUnlocked(state(500))).isTrue();
        assertThat(GateRules.noaJobGearUnlocked(state(699))).isFalse();
        assertThat(GateRules.noaJobGearUnlocked(state(700))).isTrue();
        assertThat(GateRules.noaOriginUnlocked(state(899))).isFalse();
        assertThat(GateRules.noaOriginUnlocked(state(900))).isTrue();
        assertThat(GateRules.noaFullUnlocked(state(999))).isFalse();
        assertThat(GateRules.noaFullUnlocked(state(1000))).isTrue();
    }

    /** [4] 티어는 다른 능력치와 같은 시점에 공개 */
    @Test
    void theTierOpensTogetherWithTheOtherStats() {
        for (double a : new double[] {0, 299, 300, 399, 400, 1000}) {
            assertThat(GateRules.noaTierUnlocked(state(a))).isEqualTo(GateRules.noaStatsUnlocked(state(a)));
        }
    }

    /** [5] Rowan 이스터에그 중에는 호감도 최대여도 Noa 이름, 능력치, 전체 모두 잠김 */
    @Test
    void theRowanEasterEggLocksNoaAgainEvenAtMaximumAffinity() {
        var egg = new GateState("Alex", Map.of("noa", 1000.0), Set.of("NOA_NAME_REVEALED"), true, false, "salt");
        assertThat(GateRules.noaNameUnlocked(egg)).isFalse();
        assertThat(GateRules.noaStatsUnlocked(egg)).isFalse();
        assertThat(GateRules.noaFullUnlocked(egg)).isFalse();
    }

    /** [6] 플레이어가 Noa 본인이면 모든 정보 공개 */
    @Test
    void ariaIsNotASecretFromThePlayerWhoPlaysHer() {
        var noa = new GateState("Noa", Map.of(), Set.of(), false, false, "salt");
        assertThat(GateRules.noaNameUnlocked(noa)).isTrue();
        assertThat(GateRules.noaFullUnlocked(noa)).isTrue();
    }

    /** [7] Rowan 승격은 ROWAN_LOVER_DECEASED 마일스톤과 호감도 300 모두 필요, Victor 사망 인지는 마일스톤만으로 판정 */
    @Test
    void rowanPromotionNeedsVictorDeathAndAffinity300() {
        var s = (java.util.function.BiFunction<Double, String[], GateState>) (a, m) ->
                new GateState("Alex", Map.of("rowan", a), Set.of(m), false, false, "salt");
        assertThat(GateRules.rowanPromoted(s.apply(300.0, new String[] {}))).isFalse();
        assertThat(GateRules.rowanPromoted(s.apply(299.0, new String[] {"ROWAN_LOVER_DECEASED"}))).isFalse();
        assertThat(GateRules.rowanPromoted(s.apply(300.0, new String[] {"ROWAN_LOVER_DECEASED"}))).isTrue();
        assertThat(GateRules.victorDeathKnown(s.apply(0.0, new String[] {"ROWAN_LOVER_DECEASED"}))).isTrue();
    }

    /** [8] Echo는 Alex 플레이어가 ECHO_ENCOUNTERED 이후에만 노출, 정체 공개는 호감도 800 또는 ECHO_REVEALED */
    @Test
    void echoExistsOnlyForAlexAfterTheEncounter() {
        var met = new GateState("Alex", Map.of(), Set.of("ECHO_ENCOUNTERED"), false, false, "salt");
        assertThat(GateRules.echoVisible(met)).isTrue();
        assertThat(GateRules.echoRevealed(met)).isFalse();
        assertThat(GateRules.echoVisible(new GateState("Alex", Map.of(), Set.of(), false, false, "salt"))).isFalse();
        assertThat(GateRules.echoVisible(new GateState("Jules", Map.of(), Set.of("ECHO_ENCOUNTERED"), false, false, "salt"))).isFalse();
        assertThat(GateRules.echoRevealed(new GateState("Alex", Map.of("echo", 800.0), Set.of("ECHO_ENCOUNTERED"), false, false, "salt"))).isTrue();
        assertThat(GateRules.echoRevealed(new GateState("Alex", Map.of(), Set.of("ECHO_REVEALED"), false, false, "salt"))).isTrue();
    }
}
