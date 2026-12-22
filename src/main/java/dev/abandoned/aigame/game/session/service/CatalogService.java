package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게임 생성 전 캐릭터 선택 화면용 데이터 제공 (플레이 가능 캐릭터, 시작 호감도 매트릭스 출연진, 공개 로어).
 * 선택 화면(PlayerSetup.tsx)이 Noa를 단계적으로 공개하므로 계정 진행도(전 게임 중 Noa 최고 호감도) 기준으로 가리고, 그 전에는 Noa 정보를 보내지 않는다.
 */
@Service
public class CatalogService {
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final String HIDDEN = "???";

    private final GameData data;
    private final ProgressService progress;

    /** [0] 지금 게임 언어의 데이터 묶음 (catalog(userId, lang) 이 언어 범위를 열어 둔다) */
    private GameData data() {
        return data.forLanguage(dev.abandoned.aigame.game.PromptLanguage.current());
    }

    public CatalogService(GameData data, ProgressService progress) {
        this.data = data;
        this.progress = progress;
    }

    /**
     * [1] 캐릭터 선택 화면용 카탈로그 생성 (모델명, 프리셋, 출연진, 로어)
     *
     * @return 계정의 Noa 최고 호감도로 가린 카탈로그
     */
    public ObjectNode catalog(long userId) {
        return catalog(userId, null);
    }

    /**
     * [1-0] 게임 언어로 카탈로그 생성 (해당 언어 파일이 없는 항목은 한국어 원본)
     *
     * @param lang 서버가 지원 언어로 정리한 언어 코드 (없으면 한국어)
     */
    public ObjectNode catalog(long userId, String lang) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(lang)) {
            return catalogIn(userId);
        }
    }

    private ObjectNode catalogIn(long userId) {
        double noa = progress.progress(userId).path("highestNoaAffinity").asDouble(0);
        ObjectNode out = F.objectNode();
        ObjectNode models = out.putObject("models");
        models.put("narrative", data().narrativeModel());
        models.put("status", data().statusModel());
        out.set("presets", presets(noa));
        out.set("cast", cast(noa));
        out.set("lore", loreWithDeadFlag());
        out.set("orphanage", data().orphanageLore());
        return out;
    }

    /**
     * [1-1] 도감 로어 사본 생성: 인물마다 상태 문자열을 해석한 dead 플래그 추가
     *
     * 화면이 상태 문자열을 직접 비교하지 않게 서버가 사망 여부를 판정해 내려준다.
     */
    private JsonNode loreWithDeadFlag() {
        JsonNode lore = data().legacyLoreData().deepCopy();
        for (JsonNode c : lore.path("characters")) {
            if (c instanceof ObjectNode o) o.put("dead", dev.abandoned.aigame.view.StatusText.isDead(o.path("status").asString("")));
        }
        return lore;
    }

    /**
     * [2] 프리셋 캐릭터 목록 생성 (Noa는 호감도 구간별로 단계 공개)
     *
     * Noa 공개 기준: 이름 150, 나이, 성별, 티어 300, 사이버웨어 700, 배경 900, 전부 1000. 호감도 1000 미만이면 initialTier 제거.
     *
     * @param noaAffinity 계정의 Noa 최고 호감도
     */
    ArrayNode presets(double noaAffinity) {
        ArrayNode list = F.arrayNode();
        for (JsonNode p : data().presetCharacters()) {
            ObjectNode copy = (ObjectNode) p.deepCopy();
            if (CharacterNames.is(p.path("name").asString(""), "noa") && noaAffinity < 1000) {
                copy.put("hiddenChar", true);
                copy.put("name", noaAffinity >= 150 ? p.path("name").asString() : "??");   // "Noa"와 같은 길이(2자) 유지: 화면이 글자 단위로 가림 처리
                copy.put("age", noaAffinity >= 300 ? p.path("age").asString() : obscure(p.path("age").asString(), noaAffinity));
                copy.put("gender", noaAffinity >= 300 ? p.path("gender").asString() : obscure(p.path("gender").asString(), noaAffinity));
                copy.put("tier", noaAffinity >= 300 ? p.path("tier").asString() : obscure(p.path("tier").asString(), noaAffinity));
                copy.put("cyberware", noaAffinity >= 700 ? p.path("cyberware").asString() : obscure(p.path("cyberware").asString(), noaAffinity));
                copy.put("background", noaAffinity >= 900 ? p.path("background").asString() : obscure(p.path("background").asString(), noaAffinity));
                copy.remove("initialTier");   // 선택 화면에 표시하지 않고, 티어는 300 전까지 비밀
            } else if (CharacterNames.is(p.path("name").asString(""), "noa")) {
                copy.put("hiddenChar", true);
            }
            attachDisplayName(copy, CharacterNames.idOf(p.path("name").asString("")), noaAffinity);
            list.add(copy);
        }
        return list;
    }

    /**
     * [3] 시작 호감도 매트릭스용 출연진 목록 생성 (Noa는 호감도 1000 전까지 이름 비공개)
     */
    ArrayNode cast(double noaAffinity) {
        ArrayNode list = F.arrayNode();
        for (ObjectNode c : data().coreLoreData()) {
            String id = c.path("id").asString("");
            ObjectNode n = list.addObject();
            n.put("id", id);
            if (id.equals("noa")) n.put("hiddenChar", true);
            n.put("name", id.equals("noa") && noaAffinity < 1000 ? HIDDEN : c.path("name").asString("").split(" ")[0]);
            attachDisplayName(n, id, noaAffinity);
        }
        return list;
    }

    /**
     * [3-1] 한국어가 아닌 게임 언어일 때 화면에 보일 이름(displayName) 추가
     *
     * name 은 판정과 전송에 쓰는 식별자라 그대로 두고, 화면이 displayName 을 우선 보여 준다. Noa는 호감도 1000 전까지 붙이지 않는다.
     *
     * @param id 인물 id (알 수 없으면 null)
     */
    private void attachDisplayName(ObjectNode node, String id, double noaAffinity) {
        if (!CharacterNames.showsEnglishName(dev.abandoned.aigame.game.PromptLanguage.current()) || id == null) return;
        if (id.equals("noa") && noaAffinity < 1000) return;
        String english = data().englishNameOf(id);
        if (english != null) node.put("displayName", english);
    }

    /**
     * [4] 호감도 비율만큼만 글자를 공개하고 나머지를 가림 문자로 치환
     *
     * TS PlayerSetup 의 obscureText 이식. JavaScript split('') 과 같이 UTF-16 단위로 처리한다. 공백, 줄바꿈, 대괄호, 콜론, 하이픈은 유지.
     *
     * @param affinity 공개 비율 기준 호감도 (1000 이상이면 전체 공개)
     */
    static String obscure(String text, double affinity) {
        if (affinity >= 1000) return text;
        double revealRatio = Math.max(0, Math.min(1, affinity / 1000));
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\n' || c == '[' || c == ']' || c == ':' || c == '-') { out.append(c); continue; }
            int seed = (i * 137 + text.length()) % 100;
            out.append((seed / 100.0) < revealRatio ? c : '█');
        }
        return out.toString();
    }
}
