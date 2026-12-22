package dev.abandoned.aigame.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 상태 블록 분리 검증: StatusAssemblyService 이 만드는 문구 형식을 구조화 데이터로 되읽는다. */
class StatusBlockParserTest {

    private static final String BLOCK = """

            [ 👤 CHARACTER REGISTRY ]
            - Alex / 22 / 남성 / 45 / 용병
            - Jules / 21 / 여성 / 40 / 해커
            - Victor / 24 / 남성 / 50 / 사망

            [ 📊 RELATIONSHIP UPDATE ]
            - Rowan / 299% (변화: 250% -> 299%)
            - Jules / 30%

            [ ⚠️ NEURAL LINK STATUS ]
            현재 상태: (45 / 80% / 90%)
            장착 사이버웨어: (없음)
            부상 및 복장: (왼팔 부상)
            주변 분위기/위협: (낮음)
            전술 분석: (70%)""";

    /** [1] 본문과 블록을 나누고, 블록의 각 값을 구조화 */
    @Test
    void theAssembledBlockIsReadBackAsStructuredData() {
        var r = StatusBlockParser.split("그는 문을 열었다." + BLOCK, Set.of("Victor"));
        assertThat(r.narrative()).isEqualTo("그는 문을 열었다.");
        JsonNode b = r.block();
        assertThat(b.get("registry").size()).isEqualTo(2);                       // 사망자는 목록에서 제외
        assertThat(b.get("registry").get(1).get("name").stringValue()).isEqualTo("Jules");
        assertThat(b.get("registry").get(1).get("specialty").stringValue()).isEqualTo("해커");
        assertThat(b.get("relationships").size()).isEqualTo(2);
        assertThat(b.get("relationships").get(0).get("affinity").asInt()).isEqualTo(299);
        assertThat(b.get("relationships").get(0).get("from").asInt()).isEqualTo(250);
        assertThat(b.get("relationships").get(0).get("rowanSecret").asBoolean()).isTrue();
        assertThat(b.get("relationships").get(1).has("from")).isFalse();
        assertThat(b.get("relationships").get(1).get("rowanSecret").asBoolean()).isFalse();
        JsonNode n = b.get("neuralLink");
        assertThat(n.get("tier").stringValue()).isEqualTo("45");
        assertThat(n.get("vitality").stringValue()).isEqualTo("80");
        assertThat(n.get("neuralStability").stringValue()).isEqualTo("90");
        assertThat(n.get("cyberware").stringValue()).isEqualTo("없음");
        assertThat(n.get("injuries").stringValue()).isEqualTo("왼팔 부상");
        assertThat(n.get("threat").stringValue()).isEqualTo("낮음");
        assertThat(n.get("survival").stringValue()).isEqualTo("70");
    }

    /** [2] 관계 변화가 없는 턴은 빈 목록 */
    @Test
    void noChangeMeansAnEmptyRelationshipList() {
        var r = StatusBlockParser.split("본문" + BLOCK.replace("- Rowan / 299% (변화: 250% -> 299%)\n- Jules / 30%", "- 변화 없음"), Set.of());
        assertThat(r.block().get("relationships").size()).isEqualTo(0);
    }

    /** [2-1] 등록부만 있는 블록(첫 안내 메시지)은 관계와 신경 링크 구역을 만들지 않는다 */
    @Test
    void sectionsThatAreNotInTheTextAreNotInTheBlock() {
        var r = StatusBlockParser.split("본문\n\n[ 👤 CHARACTER REGISTRY ]\n- Alex / 22 / 남성 / 45 / 용병", Set.of());
        assertThat(r.block().get("registry").size()).isEqualTo(1);
        assertThat(r.block().has("relationships")).isFalse();
        assertThat(r.block().has("neuralLink")).isFalse();
    }

    /** [3] 블록 머리말이 없으면 본문 전체를 그대로 반환, 해석할 수 없는 줄은 unparsed 에 담아 나머지는 구조화 */
    @Test
    void unknownLinesAreKeptWithoutGivingUpTheBlock() {
        assertThat(StatusBlockParser.split("평범한 본문", Set.of()).block()).isNull();
        var r = StatusBlockParser.split("본문\n\n[ 👤 CHARACTER REGISTRY ]\n- Alex / 22 / 남성 / 45 / 용병\n- 이상한 줄", Set.of());
        assertThat(r.narrative()).isEqualTo("본문");
        assertThat(r.block().get("registry").size()).isEqualTo(1);
        assertThat(r.block().get("unparsed").get(0).stringValue()).isEqualTo("- 이상한 줄");
    }

    /** [4] 특기에 " / " 가 들어 있어도(예: 반토르 이사 / Rowan의 연인) 블록 전체가 구조화된다 */
    @Test
    void aSpecialtyMayContainSlashes() {
        var r = StatusBlockParser.split("본문\n\n[ 👤 CHARACTER REGISTRY ]\n- Victor (Victor) / 45세 / 남성 / 53 / 반토르 이사 / Rowan의 연인", Set.of());
        assertThat(r.block().get("registry").get(0).get("specialty").stringValue()).isEqualTo("반토르 이사 / Rowan의 연인");
        assertThat(r.block().has("unparsed")).isFalse();
    }

    /** 다른 언어 로그를 내보낼 때 상태 블록 줄의 라벨만 그 언어 문구로 바뀌고 값과 이야기 본문은 그대로다 */
    @Test
    void localizeLabelsKeepsValuesAndNarrative() {
        java.util.Map<String, String> en = java.util.Map.of(
                "chat.block.state", "Current state: ({tier} / {vitality}% / {stability}%)", "chat.k004", "Equipped cyberware:",
                "chat.block.injuries", "Injuries and attire: ({value})", "chat.block.threat", "Surroundings / threat: ({value})",
                "chat.block.survival", "Tactical analysis: ({value}%)", "chat.block.noChange", "No change", "chat.block.change", " (change: {from}% -> {to}%)");
        String text = "He nodded.\n\n[ ⚠️ NEURAL LINK STATUS ]\n현재 상태: (45 / 100% / 85%)\n장착 사이버웨어: (basic)\n부상 및 복장: (Stable)\n주변 분위기/위협: (Low)\n전술 분석: (95%)"
                + "\n- 변화 없음\n- Rowan / 120% (변화: 100% -> 120%)";
        assertThat(StatusBlockParser.localizeLabels(text, en::get)).isEqualTo("He nodded.\n\n[ ⚠️ NEURAL LINK STATUS ]\nCurrent state: (45 / 100% / 85%)\nEquipped cyberware: (basic)\n"
                + "Injuries and attire: (Stable)\nSurroundings / threat: (Low)\nTactical analysis: (95%)\n- No change\n- Rowan / 120% (change: 100% -> 120%)");
        assertThat(StatusBlockParser.localizeLabels(null, en::get)).isNull();
    }
}
