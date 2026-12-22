package dev.abandoned.aigame.ui;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.ClasspathGameData;
import dev.abandoned.aigame.game.GameData;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 화면이 글자가 아니라 식별자로 쓰는 문구 키는 그 언어 게임 데이터의 프리셋 이름과 같아야 한다 (다르면 화면이 캐릭터를 찾지 못한다). */
class IdentifierKeysTest {

    /** 프런트엔드 PlayerSetup 이 프리셋 캐릭터 이름(그 언어 게임 데이터의 이름)으로 찾는 값, 화면에 나오는 순서 */
    static final List<String> IDENTIFIER_KEYS = List.of("setup.k001", "setup.k002", "setup.k003", "setup.k004");
    private static final List<String> PRESET_IDS = List.of("alex", "rowan", "wren", "jules");

    private static Map<String, String> read(String lang) throws Exception {
        try (InputStream in = IdentifierKeysTest.class.getResourceAsStream("/i18n/" + lang + "/setup.json")) {
            return JsonMapper.builder().build().readValue(in, new TypeReference<Map<String, String>>() {});
        }
    }

    private static String presetName(GameData data, String id) {
        for (JsonNode p : data.presetCharacters()) {
            if (id.equals(data.nameToIdMap().get(p.path("name").asString("")))) return p.path("name").asString("");
        }
        return null;
    }

    /** [1] 각 언어의 식별자 키 값이 그 언어 게임 데이터의 프리셋 이름과 같다 */
    @Test
    void identifierKeysMatchThePresetNamesOfTheirLanguage() throws Exception {
        GameData root = new ClasspathGameData();
        for (String lang : List.of("ko", "en")) {
            Map<String, String> texts = read(lang);
            GameData data = root.forLanguage(lang);
            for (int i = 0; i < IDENTIFIER_KEYS.size(); i++) {
                assertThat(texts.get(IDENTIFIER_KEYS.get(i))).as(lang + " " + IDENTIFIER_KEYS.get(i)).isEqualTo(presetName(data, PRESET_IDS.get(i)));
            }
        }
    }
}
