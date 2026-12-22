package dev.abandoned.aigame.gemini.service;

import dev.abandoned.aigame.common.KoreanJosa;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.PromptLanguage;
import dev.abandoned.aigame.game.StoryTexts;
import static dev.abandoned.aigame.gemini.support.JsValue.*;

import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.gemini.support.GeminiText;
import dev.abandoned.aigame.gemini.support.JsValue.JsTypeError;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * TS geminiBackend.ts 의 mergeStatus() 이식. 모델 상태 JSON 을 이전 GameStatus 에 병합하며 호감도 제한과 마일스톤 부수 효과를 강제한다.
 *
 * 객체는 의도적으로 타입 없이(ObjectNode) 두고 여러 맵이 같은 노드 인스턴스를 공유한다.
 * 원본이 공유 참조를 직접 수정했고(예: {@code npcs} 와 {@code allEncounteredNPCs} 에 함께 든 NPC) 이후 단계가 그 동작에 의존하므로 복사로 바꾸지 말 것.
 */
@Service
public class StatusMergeService {

    private static final Pattern NOA = re("noa|Noa|N0-A|알수없는존재|\\?\\?\\?|미지의여성|정체불명의해커|홀로그램여성|" + CharacterNames.JA_NOA + "|正体不明の存在|謎の女性|未知の女性|正体不明のハッカー|ホログラムの女性", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROWAN = re("rowan|Rowan|" + CharacterNames.JA_ROWAN, Pattern.CASE_INSENSITIVE);
    private static final Pattern ECHO = re("echo|Echo|기계" + S + "*소녀|죽은" + S + "*첫사랑|습격자|" + CharacterNames.JA_ECHO + "|機械の?少女|死んだ初恋|襲撃者", Pattern.CASE_INSENSITIVE);
    private static final Pattern STRIP_PARENS = re(S + "*\\(" + DOT + "*?\\)");
    private static final Pattern MD_MARKS = re("[*_]");
    private static final Pattern NON_DIGITS = re("[^0-9]");
    private static final List<String> UNKNOWN_IDS = List.of("unknown", "error", "null", "none");
    private static final List<String> UNKNOWN_VALUES = List.of("불명", "??", "알수없음", "unknown", "不明", "不詳");

    private final GeminiText text;
    private final GameData data;

    private final StoryTexts story;

    /** 서비스를 직접 만드는 테스트용 (한국어 문구) */
    public StatusMergeService(GeminiText text, GameData data) {
        this(text, data, StoryTexts.standalone(data));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public StatusMergeService(GeminiText text, GameData data, StoryTexts story) {
        this.story = story;
        this.text = text;
        this.data = data;
    }

    /** [1] 프로필 이름 정규화 (TS 원본: {@code cleanName(profile?.name || '')}) */
    private String nameOf(JsonNode profile) {
        JsonNode n = opt(profile, "name");
        return truthy(n) ? text.cleanName(n) : "";
    }

    /**
     * [2] 이름과 ID 힌트로 캐릭터 표준 ID 결정
     *
     * 우선순위: Noa/Rowan 이름 패턴, Echo 패턴(플레이어가 "Alex" 일 때만), 코어 데이터의 이름 일치, 모델이 준 유효한 ID, 이름 역조회, 정규화 이름.
     *
     * @param id 모델이 준 ID 힌트 (undefined 허용)
     * @throws JsTypeError 코어 데이터가 배열이 아니거나 id 가 문자열이 아닌 truthy 값일 때 발생
     */
    private String resolveId(JsonNode profile, JsonNode latestCoreData, JsonNode name, JsonNode id) {
        String cleaned = text.cleanName(name);

        if (NOA.matcher(cleaned).find()) return "noa";
        if (ROWAN.matcher(cleaned).find()) return "rowan";
        if (CharacterNames.isAlex(opt(profile, "name")) && ECHO.matcher(cleaned).find()) return "echo";

        for (JsonNode c : requireArray(latestCoreData, "find")) {
            if (text.cleanName(get(c, "name")).equals(cleaned)) return str(get(c, "id"));
        }

        if (truthy(id)) {
            if (!isString(id)) throw new JsTypeError("id.trim is not a function");
            String s = id.stringValue();
            if (!s.equals("undefined") && !trim(s).isEmpty() && !UNKNOWN_IDS.contains(s.toLowerCase(java.util.Locale.ROOT)) && !s.equals(cleaned)) return s;
        }

        String byId = text.idToName(cleaned.toLowerCase(java.util.Locale.ROOT));
        return byId != null ? byId : cleaned;
    }

    /**
     * [3] 상태 수치 파싱 (TS 원본 parseNum(val, fallback))
     *
     * 숫자면 그대로, 아니면 문자열에서 숫자 외 문자를 제거해 변환하고, 숫자가 없으면 fallback. NaN 가능.
     */
    private static double parseNum(JsonNode val, JsonNode fallback) {
        if (val != null && val.isNumber()) return val.doubleValue();
        String digits = NON_DIGITS.matcher(str(val)).replaceAll("");
        if (!digits.isEmpty()) return new java.math.BigDecimal(digits).doubleValue();
        return toNumber(fallback);
    }

    /** [4] 괄호 부분(앞 공백 포함) 제거 후 JS trim (falsy 값이면 "") */
    private static String stripParentheses(JsonNode value) {
        return truthy(value) ? trim(STRIP_PARENS.matcher(str(value)).replaceAll("")) : "";
    }

    /**
     * [5] 문자열 노드 강제 변환
     *
     * @param method 오류 메시지에 쓸 호출 메서드 이름
     * @throws JsTypeError 문자열이 아니면 발생 (JS 의 메서드 호출 TypeError 재현)
     */
    private static String requireString(JsonNode n, String method) {
        if (!isString(n)) throw new JsTypeError("Cannot read properties of " + (undefined(n) ? "undefined" : "a non-string value") + " (reading '" + method + "')");
        return n.stringValue();
    }

    /**
     * [6] 모델 상태와 이전 상태 병합
     *
     * NPC, 관계, 기억, 로그를 정규화 ID 기준으로 합치고 호감도 상한/하한(Rowan 300/299, Noa 149, Echo 799)을 마일스톤 기준으로 강제한다.
     * Victor 사망 후에는 Rowan 관련 NPC/코어 데이터를 승격 상태로 고정. tier/vitality/neuralStability/survivalChance 는 범위로 보정.
     *
     * @param parsedData 모델이 낸 상태 JSON
     * @param seenMilestones 이미 본 마일스톤 + 이번에 감지된 마일스톤
     * @throws JsTypeError 입력 JSON 의 타입이 JS 원본이 처리하지 못하는 형태일 때 발생
     */
    public ObjectNode merge(ObjectNode parsedData, JsonNode previousStatus, JsonNode latestCoreData, JsonNode profile, List<String> seenMilestones) {
        final boolean loverDeceased = seenMilestones.contains("ROWAN_LOVER_DECEASED");

        // NPC 기억 병합
        JsonNode prevMemory = opt(previousStatus, "npcMemory");
        JsonNode parsedMemory = truthy(prevMemory) ? prevMemory : obj();
        JsonNode newMemory = opt(parsedData, "npcMemory");
        if (truthy(newMemory)) {
            if (newMemory.isArray()) {
                ObjectNode memRecord = spreadCopy(prevMemory);
                for (JsonNode item : newMemory) {
                    if (truthy(get(item, "name")) && truthy(get(item, "memory"))) {
                        String targetId = resolveId(profile, latestCoreData, get(item, "name"), orMissing(null));
                        JsonNode finalName = get(item, "name");
                        if (targetId.equals("noa")) finalName = text(CharacterNames.nameOf("noa", PromptLanguage.current()));
                        memRecord.set(str(finalName), get(item, "memory"));
                    }
                }
                parsedMemory = memRecord;
            } else if (newMemory.isObject()) {
                ObjectNode m = spreadCopy(prevMemory);
                spreadInto(m, newMemory);
                parsedMemory = m;
            }
        }

        Map<String, ObjectNode> mergedNpcsMap = new LinkedHashMap<>();
        Iterable<JsonNode> prevNpcs = arrOrEmpty(opt(previousStatus, "npcs"), "previousStatus.npcs");
        Iterable<JsonNode> prevAllEncountered = arrOrEmpty(opt(previousStatus, "allEncounteredNPCs"), "previousStatus.allEncounteredNPCs");

        Map<String, ObjectNode> prevNpcsMap = new LinkedHashMap<>();
        for (JsonNode npc : prevNpcs) {
            if (truthy(npc) && truthy(opt(npc, "name"))) {
                String id = resolveId(profile, latestCoreData, get(npc, "name"), opt(npc, "id"));
                ObjectNode copy = spreadCopy(npc);
                copy.put("id", id);
                prevNpcsMap.put(id, copy);
            }
        }

        Map<String, ObjectNode> allEncounteredMap = new LinkedHashMap<>();
        for (JsonNode npc : prevAllEncountered) {
            if (truthy(npc) && truthy(opt(npc, "name"))) {
                String id = resolveId(profile, latestCoreData, get(npc, "name"), opt(npc, "id"));
                ObjectNode copy = spreadCopy(npc);
                copy.put("id", id);
                allEncounteredMap.put(id, copy);
            }
        }

        // Rowan 호감도 게이트 (이전/현재 값 기준)
        Iterable<JsonNode> prevRelationships = arrOrEmpty(opt(previousStatus, "relationships"), "previousStatus.relationships");
        JsonNode prevRowanRel = null;
        for (JsonNode r : prevRelationships) {
            if (truthy(r) && truthy(opt(r, "targetName")) && resolveId(profile, latestCoreData, get(r, "targetName"), opt(r, "targetId")).equals("rowan")) { prevRowanRel = r; break; }
        }
        JsonNode prevRowanAffinity = prevRowanRel != null ? opt(prevRowanRel, "affinity") : num(0);

        JsonNode parsedRelationshipsNode = opt(parsedData, "relationships");
        JsonNode currentRowanRel = null;
        if (parsedRelationshipsNode.isArray()) {
            for (JsonNode r : parsedRelationshipsNode) {
                if (truthy(r) && truthy(opt(r, "targetName")) && resolveId(profile, latestCoreData, get(r, "targetName"), opt(r, "targetId")).equals("rowan")) { currentRowanRel = r; break; }
            }
        }
        JsonNode currentRowanAffinity = currentRowanRel != null ? opt(currentRowanRel, "affinity") : prevRowanAffinity;

        boolean isRowanAffinity300Plus = toNumber(currentRowanAffinity) >= 300;
        boolean isRowanAffinity1000Plus = toNumber(currentRowanAffinity) >= 1000;

        JsonNode liveCoreData = truthy(latestCoreData) ? latestCoreData : orMissing(opt(previousStatus, "liveCoreData"));
        if (!truthy(liveCoreData)) liveCoreData = F.arrayNode();

        // NPC 병합
        JsonNode parsedNpcs = opt(parsedData, "npcs");
        if (parsedNpcs.isArray()) {
            for (JsonNode parsedNpc : parsedNpcs) {
                if (!truthy(get(parsedNpc, "name"))) continue;

                String id = resolveId(profile, latestCoreData, get(parsedNpc, "name"), opt(parsedNpc, "id"));
                ObjectNode existingNpc = prevNpcsMap.get(id);

                String profileKey = nameOf(profile);
                boolean isPlayer = id.equals("player") || id.equals(text.idForName(profileKey.toLowerCase(java.util.Locale.ROOT)))
                        || text.cleanName(get(parsedNpc, "name")).equals(profileKey);

                JsonNode finalName = text(text.cleanName(get(parsedNpc, "name")));
                JsonNode finalTier = get(parsedNpc, "tier");
                JsonNode finalSpecialty = get(parsedNpc, "specialty");

                JsonNode coreEntry = null;
                for (JsonNode c : requireArray(liveCoreData, "find")) if (strictEq(get(c, "id"), text(id))) { coreEntry = c; break; }
                boolean isCoreNpc = coreEntry != null;

                if (!truthy(finalSpecialty) || isUnknownSpecialty(finalSpecialty)) {
                    if (existingNpc != null && truthy(opt(existingNpc, "specialty")) && !isUnspecified(opt(existingNpc, "specialty"))) {
                        finalSpecialty = existingNpc.get("specialty");
                    } else if (coreEntry != null) {
                        finalSpecialty = get(coreEntry, "job");
                    }
                }

                if (!truthy(finalTier) || strictEq(finalTier, "???") || strictEq(finalTier, "unknown")) {
                    if (existingNpc != null && truthy(opt(existingNpc, "tier")) && !strictEq(opt(existingNpc, "tier"), "???")) {
                        finalTier = existingNpc.get("tier");
                    } else if (coreEntry != null) {
                        finalTier = get(coreEntry, "tier");
                    }
                }

                if (id.equals("noa")) {
                    finalName = text(CharacterNames.nameOf("noa", PromptLanguage.current()));
                    if (coreEntry != null) finalTier = get(coreEntry, "tier");
                }

                if (id.equals("rowan") && isRowanAffinity300Plus && loverDeceased) {
                    finalSpecialty = text(story.get("story.rowan_director"));
                    finalTier = text("53");
                }

                if (isPlayer && isRowanAffinity1000Plus) finalSpecialty = text(story.get("story.rowan_doll"));

                JsonNode finalAge = or(opt(parsedNpc, "age"), opt(existingNpc, "age"), text(story.get("status.age_twenties")));
                JsonNode finalGender = or(opt(parsedNpc, "gender"), opt(existingNpc, "gender"), text(story.get("status.unknown")));

                if (isCoreNpc) {
                    finalName = get(coreEntry, "name");
                    finalAge = get(coreEntry, "age");
                    finalGender = get(coreEntry, "gender");
                } else {
                    if (truthy(get(parsedNpc, "name"))) finalName = text(text.cleanName(get(parsedNpc, "name")));
                    JsonNode pa = get(parsedNpc, "age");
                    if (truthy(pa) && !isUnknownValue(pa)) finalAge = pa;
                    JsonNode pg = get(parsedNpc, "gender");
                    if (truthy(pg) && !isUnknownValue(pg)) finalGender = pg;
                }

                if (id.equals("rowan_lover") && loverDeceased) {
                    ObjectNode deadVictor = obj();
                    spreadInto(deadVictor, existingNpc);
                    spreadInto(deadVictor, parsedNpc);
                    deadVictor.put("id", id);
                    deadVictor.put("name", CharacterNames.labelOf("victor", PromptLanguage.current()));
                    deadVictor.put("age", story.get("story.victor_age"));
                    deadVictor.put("gender", story.get("story.victor_gender"));
                    deadVictor.put("status", story.get("story.victor_status_dead"));
                    deadVictor.put("action", story.get("story.victor_action_dead"));
                    allEncounteredMap.put(id, deadVictor);
                    continue;
                }

                ObjectNode newNpcData = obj();
                spreadInto(newNpcData, existingNpc);
                spreadInto(newNpcData, parsedNpc);
                newNpcData.put("id", id);
                put(newNpcData, "name", finalName);
                newNpcData.put("age", str(finalAge));
                put(newNpcData, "gender", finalGender);
                newNpcData.put("tier", str(truthy(finalTier) ? finalTier : text("0")));
                put(newNpcData, "specialty", or(finalSpecialty, opt(existingNpc, "specialty"), text(story.get("status.unknown"))));
                put(newNpcData, "status", or(opt(parsedNpc, "status"), opt(existingNpc, "status"), text(story.get("status.active"))));
                put(newNpcData, "action", or(opt(parsedNpc, "action"), opt(existingNpc, "action"), text(story.get("status.idle"))));

                mergedNpcsMap.put(id, newNpcData);
                allEncounteredMap.put(id, newNpcData);
            }
        } else {
            for (JsonNode npc : prevNpcs) {
                String id = resolveId(profile, latestCoreData, get(npc, "name"), opt(npc, "id"));
                ObjectNode copy = spreadCopy(npc);
                copy.put("id", id);
                mergedNpcsMap.put(id, copy);
            }
        }

        ObjectNode rowanEncountered = allEncounteredMap.get("rowan");
        if (rowanEncountered != null && isRowanAffinity300Plus && loverDeceased) {
            rowanEncountered.put("specialty", story.get("story.rowan_director"));
            rowanEncountered.put("tier", "53");
        }

        // 관계 병합
        Map<String, ObjectNode> mergedRelationshipsMap = new LinkedHashMap<>();
        for (JsonNode rel : prevRelationships) {
            if (truthy(rel) && truthy(opt(rel, "targetId"))) {
                JsonNode targetId = get(rel, "targetId");
                String tid = str(targetId);
                if (tid.equals("rowan_lover") && loverDeceased) continue;
                JsonNode affinity = opt(rel, "affinity");
                if (tid.equals("rowan")) {
                    affinity = loverDeceased ? num(Math.max(toNumber(affinity), 300)) : num(Math.min(toNumber(affinity), 299));
                } else if (tid.equals("noa")) {
                    if (!seenMilestones.contains("NOA_NAME_REVEALED")) affinity = num(Math.min(toNumber(affinity), 149));
                    if (seenMilestones.contains("RESCUE_CAP")) affinity = num(Math.min(toNumber(affinity), 999));   // Quill 구출 수락 전에는 1000 도달 불가
                } else if (tid.equals("echo")) {
                    if (!seenMilestones.contains("ECHO_REVEALED")) affinity = num(Math.min(toNumber(affinity), 799));
                }
                ObjectNode copy = spreadCopy(rel);
                put(copy, "affinity", affinity);
                mergedRelationshipsMap.put(tid, copy);
            }
        }

        if (parsedRelationshipsNode.isArray()) {
            for (JsonNode rel : parsedRelationshipsNode) {
                if (!truthy(rel) || !truthy(get(rel, "targetName"))) continue;
                String targetId = resolveId(profile, latestCoreData, get(rel, "targetName"), opt(rel, "targetId"));
                if (targetId.equals("player") || CharacterNames.isPlayerLabel(targetId) || targetId.equals(nameOf(profile))) continue;
                if (targetId.equals("rowan_lover") && loverDeceased) continue;

                JsonNode finalTargetName = get(rel, "targetName");
                if (targetId.equals("noa")) finalTargetName = text(CharacterNames.nameOf("noa", PromptLanguage.current()));

                JsonNode finalAffinity = get(rel, "affinity");
                if (targetId.equals("rowan")) {
                    finalAffinity = loverDeceased ? num(Math.max(toNumber(finalAffinity), 300)) : num(Math.min(toNumber(finalAffinity), 299));
                } else if (targetId.equals("noa")) {
                    if (!seenMilestones.contains("NOA_NAME_REVEALED")) finalAffinity = num(Math.min(toNumber(finalAffinity), 149));
                    if (seenMilestones.contains("RESCUE_CAP")) finalAffinity = num(Math.min(toNumber(finalAffinity), 999));   // Quill 구출 수락 전에는 1000 도달 불가
                } else if (targetId.equals("echo")) {
                    if (!seenMilestones.contains("ECHO_REVEALED")) finalAffinity = num(Math.min(toNumber(finalAffinity), 799));
                }

                ObjectNode merged = obj();
                merged.put("targetId", targetId);
                put(merged, "targetName", finalTargetName);
                put(merged, "affinity", finalAffinity);
                mergedRelationshipsMap.put(targetId, merged);
            }
        }

        // 정규화 이름 중복 제거 (코어 DB ID 가 우선)
        Map<String, ObjectNode> finalRelationshipsMap = new LinkedHashMap<>();
        Map<String, String> nameToIdMap = new LinkedHashMap<>();
        for (ObjectNode rel : new ArrayList<>(mergedRelationshipsMap.values())) {
            String cleanedName = text.cleanName(get(rel, "targetName"));
            String relId = str(rel.get("targetId"));
            String existingId = nameToIdMap.get(cleanedName);
            if (existingId != null) {
                boolean currentIsCore = anyCoreWithId(liveCoreData, relId);
                boolean existingIsCore = anyCoreWithId(liveCoreData, existingId);
                if (currentIsCore && !existingIsCore) {
                    finalRelationshipsMap.remove(existingId);
                    finalRelationshipsMap.put(relId, rel);
                    nameToIdMap.put(cleanedName, relId);
                }
            } else {
                finalRelationshipsMap.put(relId, rel);
                nameToIdMap.put(cleanedName, relId);
            }
        }

        // 로그 병합
        JsonNode prevLog = opt(previousStatus, "narrativeLog");
        JsonNode parsedLog = opt(parsedData, "narrativeLog");
        List<JsonNode> safePrevLog = prevLog.isArray() ? toList(prevLog) : List.of();
        List<JsonNode> safeParsedLog = parsedLog.isArray() ? toList(parsedLog) : List.of();

        Set<JsonNode> logSet = new LinkedHashSet<>(safePrevLog);
        logSet.addAll(safeParsedLog);
        ArrayNode currentNarrativeLog = F.arrayNode();
        logSet.forEach(currentNarrativeLog::add);

        JsonNode prevFull = opt(previousStatus, "fullNarrativeLog");
        ArrayNode fullNarrativeLog;
        if (!truthy(prevFull)) fullNarrativeLog = F.arrayNode();
        else if (prevFull.isArray()) fullNarrativeLog = (ArrayNode) prevFull;
        else throw new JsTypeError("fullNarrativeLog.includes is not a function");
        for (JsonNode log : safeParsedLog) {
            if (!includes(fullNarrativeLog, log)) fullNarrativeLog.add(log);
        }
        JsonNode prevCompressed = opt(previousStatus, "compressedMemories");
        JsonNode compressedMemories = truthy(prevCompressed) ? prevCompressed : F.arrayNode();

        // 최종 상태 조립
        ObjectNode mergedStatus = obj();
        spreadInto(mergedStatus, previousStatus);
        spreadInto(mergedStatus, parsedData);
        ArrayNode npcsArr = F.arrayNode(); mergedNpcsMap.values().forEach(npcsArr::add);
        ArrayNode allArr = F.arrayNode(); allEncounteredMap.values().forEach(allArr::add);
        ArrayNode relsArr = F.arrayNode(); finalRelationshipsMap.values().forEach(relsArr::add);
        mergedStatus.set("npcs", npcsArr);
        mergedStatus.set("allEncounteredNPCs", allArr);
        mergedStatus.set("relationships", relsArr);
        mergedStatus.set("npcMemory", parsedMemory);
        put(mergedStatus, "liveCoreData", latestCoreData);
        mergedStatus.set("narrativeLog", currentNarrativeLog);
        mergedStatus.set("fullNarrativeLog", fullNarrativeLog);
        mergedStatus.set("compressedMemories", compressedMemories);

        mergedStatus.remove("pendingNarrativeInjection");

        mergedStatus.set("tier", num(Math.max(0, parseNum(opt(mergedStatus, "tier"), opt(previousStatus, "tier")))));
        mergedStatus.set("vitality", num(Math.max(0, Math.min(100, parseNum(opt(mergedStatus, "vitality"), opt(previousStatus, "vitality"))))));
        mergedStatus.set("neuralStability", num(Math.max(0, Math.min(100, parseNum(opt(mergedStatus, "neuralStability"), opt(previousStatus, "neuralStability"))))));
        mergedStatus.set("survivalChance", num(Math.max(0, Math.min(100, parseNum(opt(mergedStatus, "survivalChance"), opt(previousStatus, "survivalChance"))))));

        JsonNode liveCore = opt(mergedStatus, "liveCoreData");
        if (truthy(liveCore)) {
            ArrayNode copies = F.arrayNode();
            for (JsonNode entry : requireArray(liveCore, "map")) copies.add(spreadCopy(entry));
            mergedStatus.set("liveCoreData", copies);

            String profileKey = nameOf(profile);
            ObjectNode playerEntry = null;
            for (JsonNode c : copies) {
                if (text.cleanName(get(c, "name")).equals(profileKey)
                        || strictEq(get(c, "id"), text(text.idForName(profileKey.toLowerCase(java.util.Locale.ROOT)) == null ? "\u0000undefined" : text.idForName(profileKey.toLowerCase(java.util.Locale.ROOT))))
                        || strictEq(get(c, "id"), "player")
                        || requireString(get(c, "id"), "startsWith").startsWith("custom_")) {
                    playerEntry = (ObjectNode) c;
                    break;
                }
            }
            if (playerEntry != null) {
                String tierStr = requireString(get(playerEntry, "tier"), "split").split(" ", -1)[0];
                String mergedTier = str(mergedStatus.get("tier"));
                if (!tierStr.equals(mergedTier)) playerEntry.put("tier", mergedTier);
                if (truthy(opt(mergedStatus, "cyberware"))) playerEntry.put("gear", stripParentheses(mergedStatus.get("cyberware")));
            }

            ObjectNode rowanCoreEntry = null;
            for (JsonNode c : copies) if (strictEq(get(c, "id"), "rowan")) { rowanCoreEntry = (ObjectNode) c; break; }
            if (rowanCoreEntry != null && isRowanAffinity300Plus && loverDeceased) {
                String playerName = truthy(opt(profile, "name")) ? story.shownName(str(opt(profile, "name")), profile) : CharacterNames.nameOf("alex", PromptLanguage.current());
                rowanCoreEntry.put("job", story.get("story.rowan_director"));
                rowanCoreEntry.put("tier", "53");
                rowanCoreEntry.put("relation", KoreanJosa.resolve(replaceAllLiteral(data.forLanguage(PromptLanguage.current()).rowanPromotedRelation(), "{{PLAYER_NAME}}", playerName)));
                rowanCoreEntry.put("background", KoreanJosa.resolve(replaceAllLiteral(data.forLanguage(PromptLanguage.current()).rowanPromotedBackground(), "{{PLAYER_NAME}}", playerName)));
            }

            for (JsonNode npc : mergedNpcsMap.values()) {
                ObjectNode coreEntry = null;
                for (JsonNode c : copies) {
                    if (strictEq(get(c, "id"), opt(npc, "id")) || text.cleanName(get(c, "name")).equals(text.cleanName(get(npc, "name")))) { coreEntry = (ObjectNode) c; break; }
                }
                if (coreEntry != null) {
                    JsonNode tier = opt(npc, "tier");
                    if (truthy(tier) && !strictEq(tier, "???")) {
                        coreEntry.put("tier", stripParentheses(text(MD_MARKS.matcher(str(tier)).replaceAll(""))));
                    }
                    JsonNode specialty = opt(npc, "specialty");
                    if (truthy(specialty) && !isUnspecified(specialty)) {
                        coreEntry.put("job", stripParentheses(text(MD_MARKS.matcher(requireString(specialty, "replace")).replaceAll(""))));
                    }
                }
            }
        }

        return mergedStatus;
    }

    /** [7] 불명 값 판정 ("불명", "??", "알수없음", "unknown") */
    private boolean isUnknownValue(JsonNode v) { return v.isString() && (UNKNOWN_VALUES.contains(v.stringValue()) || v.stringValue().equals(story.get("status.unknown"))); }

    /** [7-2] 특기 칸이 "불명" 표기인지 (게임 언어의 알 수 없음 문구 포함, "unknown" 은 포함하지 않음) */
    private boolean isUnspecified(JsonNode v) {
        return strictEq(v, "불명") || strictEq(v, story.get("status.unknown"));
    }

    /** [7-1] 특기 칸이 알 수 없음 표기인지 (불명, unknown, 게임 언어의 알 수 없음 문구) */
    private boolean isUnknownSpecialty(JsonNode v) {
        return strictEq(v, "불명") || strictEq(v, "unknown") || strictEq(v, story.get("status.unknown"));
    }

    /**
     * [8] 코어 데이터에 해당 ID 존재 여부
     *
     * @throws JsTypeError liveCoreData 가 배열이 아닐 때 발생
     */
    private static boolean anyCoreWithId(JsonNode liveCoreData, String id) {
        for (JsonNode c : requireArray(liveCoreData, "some")) if (strictEq(get(c, "id"), text(id))) return true;
        return false;
    }

    /** [9] 배열 노드의 목록 복사 */
    private static List<JsonNode> toList(JsonNode arr) {
        List<JsonNode> l = new ArrayList<>();
        arr.forEach(l::add);
        return l;
    }
}
