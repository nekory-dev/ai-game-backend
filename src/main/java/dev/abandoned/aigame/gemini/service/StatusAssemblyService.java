package dev.abandoned.aigame.gemini.service;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.StoryTexts;
import static dev.abandoned.aigame.gemini.support.JsValue.*;
import static dev.abandoned.aigame.gemini.support.GeminiPayloads.*;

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
import org.springframework.stereotype.Service;

/**
 * 최종 턴 응답 조립: 서사 뒤에 캐릭터 등록부, 관계 변화, 뉴럴 링크 상태 블록을 붙인다.
 * 플레이어 NPC 항목은 항상 코어 데이터와 프로필 기준으로 덮어쓴다.
 *
 * 최종 턴 응답 조립 명세: 서사 + 캐릭터 등록부/관계/뉴럴 링크 텍스트 블록 + 상태 JSON.
 */
@Service
public class StatusAssemblyService {

    public record Request(StringBuilder narrativeText, ObjectNode newGameStatus, JsonNode profile, JsonNode coreData, JsonNode currentStatus,
                          JsonNode statusThinking, JsonNode sources, JsonNode cacheNames, JsonNode cacheHashes,
                          JsonNode newStatusCacheName, JsonNode newStatusCacheHash, JsonNode usage, List<String> newMilestones) {}

    private final GeminiText text;
    private final GameData data;
    private final StoryTexts story;

    /** 서비스를 직접 만드는 테스트용 (한국어 문구) */
    public StatusAssemblyService(GeminiText text, GameData data) {
        this(text, data, StoryTexts.standalone(data));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public StatusAssemblyService(GeminiText text, GameData data, StoryTexts story) {
        this.text = text;
        this.data = data;
        this.story = story;
    }

    /** [1] 턴 응답 조립 (요청 값을 풀어 doAssemble 로 위임) */
    public ObjectNode assemble(Request r) {
        return doAssemble(r.narrativeText(), r.newGameStatus(), r.profile(), r.coreData(), r.currentStatus(), r.statusThinking(), r.sources(),
                r.cacheNames(), r.cacheHashes(), r.newStatusCacheName(), r.newStatusCacheHash(), r.usage(), r.newMilestones());
    }

    /**
     * [2] NPC 목록에서 플레이어 항목 조회
     *
     * @return 없으면 null
     * @throws JsTypeError npcs 가 배열이 아닐 때 발생
     */
    private JsonNode findPlayerNpc(JsonNode npcs, JsonNode profile) {
        for (JsonNode n : requireArray(npcs, "find")) if (isPlayerMatch(n, profile)) return n;
        return null;
    }

    /** [3] NPC 항목의 플레이어 일치 판정 (정규화 이름 일치, id 가 player, 또는 별칭 ID 일치) */
    private boolean isPlayerMatch(JsonNode n, JsonNode profile) {
        if (text.cleanName(get(n, "name")).equals(text.cleanName(get(profile, "name")))) return true;
        if (strictEq(get(n, "id"), "player")) return true;
        String mapped = text.idForName(text.cleanName(get(profile, "name")).toLowerCase(Locale.ROOT));
        return mapped != null && strictEq(get(n, "id"), text(mapped));
    }

    /**
     * [4] 응답 본문과 상태 JSON 조립
     *
     * 플레이어 NPC 를 상태의 npcs 에 반영하고 코어 데이터의 나이를 NPC 에 덮어쓴다. 정규화 이름이 같은 NPC 는 하나만 노출.
     * 관계 변화는 화면에 보이는 NPC 대상만 표기하며 호감도가 달라졌을 때 이전 값을 병기한다.
     *
     * @throws JsTypeError npcs/coreData/relationships 가 배열이 아닐 때 발생
     */
    private ObjectNode doAssemble(StringBuilder narrativeText, ObjectNode newGameStatus, JsonNode profile, JsonNode coreData, JsonNode currentStatus,
                                JsonNode statusThinking, JsonNode sources, JsonNode cacheNames, JsonNode cacheHashes,
                                JsonNode newStatusCacheName, JsonNode newStatusCacheHash, JsonNode usage, List<String> newMilestones) {
        StringBuilder finalText = new StringBuilder(narrativeText);
        finalText.append("\n\n[ 👤 CHARACTER REGISTRY ]");

        ArrayNode npcs = (ArrayNode) newGameStatus.get("npcs");
        Map<String, JsonNode> uniqueVisibleNpcs = new LinkedHashMap<>();

        JsonNode statusPlayerNpc = findPlayerNpc(npcs, profile);

        JsonNode playerCoreEntry = null;
        for (JsonNode c : requireArray(coreData, "find")) {
            if (text.cleanName(get(c, "name")).equals(text.cleanName(get(profile, "name")))) { playerCoreEntry = c; break; }
            String mapped = text.idForName(text.cleanName(get(profile, "name")).toLowerCase(Locale.ROOT));
            if (mapped != null && strictEq(get(c, "id"), text(mapped))) { playerCoreEntry = c; break; }
        }

        JsonNode finalSpecialty = or(opt(statusPlayerNpc, "specialty"), opt(playerCoreEntry, "job"), text(story.get("status.mercenary")));
        if (finalSpecialty != null && finalSpecialty.isString() && CharacterNames.isPlayerLabel(finalSpecialty.stringValue())) finalSpecialty = or(opt(playerCoreEntry, "job"), text(story.get("status.mercenary")));

        ObjectNode playerNpc = obj();
        put(playerNpc, "id", or(opt(playerCoreEntry, "id"), text("player")));
        put(playerNpc, "name", get(profile, "name"));
        put(playerNpc, "age", or(opt(playerCoreEntry, "age"), opt(profile, "age")));
        put(playerNpc, "gender", or(opt(playerCoreEntry, "gender"), opt(profile, "gender")));
        put(playerNpc, "tier", or(opt(statusPlayerNpc, "tier"), text(str(get(newGameStatus, "tier")))));
        put(playerNpc, "specialty", finalSpecialty);
        put(playerNpc, "status", or(opt(statusPlayerNpc, "status"), text(story.get("status.active"))));
        put(playerNpc, "action", or(opt(statusPlayerNpc, "action"), text(story.get("status.idle"))));

        int existingPlayerIndex = -1;
        for (int i = 0; i < npcs.size(); i++) if (isPlayerMatch(npcs.get(i), profile)) { existingPlayerIndex = i; break; }
        if (existingPlayerIndex != -1) npcs.set(existingPlayerIndex, playerNpc); else npcs.add(playerNpc);

        uniqueVisibleNpcs.put(text.cleanName(get(playerNpc, "name")), playerNpc);

        for (JsonNode npc : npcs) {
            JsonNode coreEntry = null;
            for (JsonNode c : requireArray(coreData, "find")) {
                if (text.cleanName(get(c, "name")).equals(text.cleanName(get(npc, "name"))) || strictEq(get(c, "id"), opt(npc, "id"))) { coreEntry = c; break; }
            }
            if (coreEntry != null && truthy(opt(coreEntry, "age"))) ((ObjectNode) npc).set("age", coreEntry.get("age"));

            String key = text.cleanName(get(npc, "name"));
            if (key.equals(text.cleanName(get(profile, "name")))) continue;
            uniqueVisibleNpcs.put(key, npc);
        }

        List<JsonNode> visibleNpcs = new ArrayList<>(uniqueVisibleNpcs.values());
        if (!visibleNpcs.isEmpty()) {
            for (JsonNode npc : visibleNpcs) finalText.append(npcLine(npc));
        } else {
            finalText.append(npcLine(playerNpc));
        }

        Set<String> visibleNames = new LinkedHashSet<>();
        for (JsonNode n : visibleNpcs) visibleNames.add(text.cleanName(get(n, "name")));
        List<JsonNode> relevant = new ArrayList<>();
        JsonNode newRels = opt(newGameStatus, "relationships");
        if (truthy(newRels)) {
            for (JsonNode rel : requireArray(newRels, "filter")) if (visibleNames.contains(text.cleanName(get(rel, "targetName")))) relevant.add(rel);
        }

        finalText.append("\n\n[ 📊 RELATIONSHIP UPDATE ]");
        if (!relevant.isEmpty()) {
            for (JsonNode rel : relevant) {
                JsonNode previousRel = null;
                for (JsonNode r : requireArray(get(currentStatus, "relationships"), "find")) if (strictEq(get(r, "targetId"), opt(rel, "targetId"))) { previousRel = r; break; }
                String changeText = previousRel != null && !strictEq(opt(previousRel, "affinity"), opt(rel, "affinity"))
                        ? " (변화: " + str(opt(previousRel, "affinity")) + "% -> " + str(opt(rel, "affinity")) + "%)" : "";
                finalText.append("\n- ").append(str(opt(rel, "targetName"))).append(" / ").append(str(opt(rel, "affinity"))).append('%').append(changeText);
            }
        } else {
            finalText.append("\n- 변화 없음");
        }

        finalText.append("\n\n").append(data.neuralLinkStatusHeader());
        finalText.append("\n현재 상태: (").append(str(opt(newGameStatus, "tier"))).append(" / ").append(str(opt(newGameStatus, "vitality"))).append("% / ").append(str(opt(newGameStatus, "neuralStability"))).append("%)");
        finalText.append("\n장착 사이버웨어: (").append(str(opt(newGameStatus, "cyberware"))).append(")");
        finalText.append("\n부상 및 복장: (").append(str(opt(newGameStatus, "injuries"))).append(")");
        finalText.append("\n주변 분위기/위협: (").append(str(opt(newGameStatus, "threatLevel"))).append(")");
        finalText.append("\n전술 분석: (").append(str(opt(newGameStatus, "survivalChance"))).append("%)");

        ObjectNode result = obj();
        result.put("text", finalText.toString());
        result.set("status", newGameStatus);
        put(result, "statusThinking", statusThinking);
        put(result, "sources", sources);
        result.set("cacheName", pair("narrative", opt(cacheNames, "narrative"), "status", newStatusCacheName));
        result.set("cacheHash", pair("narrative", truthy(cacheHashes) ? opt(cacheHashes, "narrative") : NullNode.getInstance(), "status", newStatusCacheHash));
        result.set("usage", usage);
        result.set("newMilestones", stringArray(newMilestones));
        return result;
    }

    /** [5] 등록부 NPC 한 줄 구성 (이름 / 나이 / 성별 / 티어 / 특기) */
    private static String npcLine(JsonNode npc) {
        return "\n- " + str(opt(npc, "name")) + " / " + str(opt(npc, "age")) + " / " + str(opt(npc, "gender")) + " / " + str(opt(npc, "tier")) + " / " + str(opt(npc, "specialty"));
    }
}
