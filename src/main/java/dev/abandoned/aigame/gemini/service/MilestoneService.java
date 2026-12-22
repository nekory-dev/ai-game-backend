package dev.abandoned.aigame.gemini.service;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.PromptLanguage;
import dev.abandoned.aigame.game.StoryTexts;
import static dev.abandoned.aigame.gemini.support.JsValue.*;

import dev.abandoned.aigame.gemini.support.GeminiText;
import dev.abandoned.aigame.gemini.support.JsValue.JsTypeError;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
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
import org.springframework.stereotype.Service;

/**
 * 마일스톤 태그 감지와 효과 적용. 효과는 서사 문구, 로그 항목, 호감도 하한, 다음 턴 주입 지침으로 나타난다.
 * 상태 JSON 을 직접 수정하므로 호출 순서(병합 이후)를 지켜야 한다.
 *
 * 스토리 마일스톤(Victor 사망, Noa 이름, Echo, 호감도 임계값) 감지와 서사/로그 부수 효과 적용 명세.
 */
@Service
public class MilestoneService {
    private final StoryTexts story;

    /** 서비스를 직접 만드는 테스트용 (한국어 문구) */
    public MilestoneService() {
        this(StoryTexts.standalone(null));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MilestoneService(StoryTexts story) {
        this.story = story;
    }

    private static final Pattern MILESTONE_TAGS = re("\\[" + S + "*(IDENTITY_REVEALED|TARGET_DECEASED|MISSION_REPORTED|LOG)" + S + "*:" + S + "*[^\\]]+" + S + "*\\]", Pattern.CASE_INSENSITIVE);
    private static final Logger LOG = LoggerFactory.getLogger(MilestoneService.class);

    /** 마일스톤 태그의 표준 모양 (프롬프트가 모델에게 지시하는 글자) */
    private static final String TAG_NOA_NAME = "[ IDENTITY_REVEALED : NOA_NAME ]";
    private static final String TAG_ROWAN_LOVER = "[ TARGET_DECEASED : ROWAN_LOVER ]";
    private static final String TAG_ECHO_REVELATION = "[ LOG : ECHO_REVELATION ]";
    private static final String TAG_ECHO_ENCOUNTERED = "[ LOG : ECHO_ENCOUNTERED ]";
    /** 표준 모양에서 공백과 대소문자만 달라도 같은 태그로 인식 (stripTags 와 같은 공백 정의) */
    private static final Pattern NOA_NAME_TAG = tagPattern("IDENTITY_REVEALED", "NOA_NAME");
    private static final Pattern ROWAN_LOVER_TAG = tagPattern("TARGET_DECEASED", "ROWAN_LOVER");
    private static final Pattern ECHO_REVELATION_TAG = tagPattern("LOG", "ECHO_REVELATION");
    private static final Pattern ECHO_ENCOUNTERED_TAG = tagPattern("LOG", "ECHO_ENCOUNTERED");

    private static final Pattern ROWAN_NAME = re("rowan|Rowan|" + CharacterNames.JA_ROWAN, Pattern.CASE_INSENSITIVE);
    private static final Pattern NOA_NAME = re("noa|Noa|" + CharacterNames.JA_NOA, Pattern.CASE_INSENSITIVE);
    private static final Pattern ECHO_NAME = re("echo|Echo|" + CharacterNames.JA_ECHO, Pattern.CASE_INSENSITIVE);

    /**
     * [1] 서사 태그 기반 신규 마일스톤 감지
     *
     * 태그는 표준 모양에서 공백과 대소문자만 달라도 인식한다. 화면에서 태그를 지우는 규칙(stripTags)이 이미 같은 범위를 지우므로,
     * 지워지는 태그가 효과 없이 사라지지 않게 감지도 같은 범위로 맞춘다. 표준이 아닌 모양으로 감지되면 로그를 남긴다.
     * Echo 관련 마일스톤은 플레이어 이름이 "Alex" 일 때만 감지한다.
     */
    public List<String> detect(String narrative, JsonNode profile, List<String> seen) {
        List<String> newMilestones = new ArrayList<>();
        if (!seen.contains("NOA_NAME_REVEALED") && hasTag(narrative, NOA_NAME_TAG, TAG_NOA_NAME)) newMilestones.add("NOA_NAME_REVEALED");
        if (!seen.contains("ROWAN_LOVER_DECEASED") && hasTag(narrative, ROWAN_LOVER_TAG, TAG_ROWAN_LOVER)) newMilestones.add("ROWAN_LOVER_DECEASED");
        boolean isAlex = CharacterNames.isAlex(opt(profile, "name"));
        if (isAlex && !seen.contains("ECHO_REVEALED") && hasTag(narrative, ECHO_REVELATION_TAG, TAG_ECHO_REVELATION)) newMilestones.add("ECHO_REVEALED");
        if (isAlex && !seen.contains("ECHO_ENCOUNTERED") && hasTag(narrative, ECHO_ENCOUNTERED_TAG, TAG_ECHO_ENCOUNTERED)) newMilestones.add("ECHO_ENCOUNTERED");
        return newMilestones;
    }

    /**
     * [1-1] 마일스톤 태그 정규식 생성 (공백, 대소문자 무시)
     *
     * @param kind 태그 종류 (예: TARGET_DECEASED)
     * @param value 태그 값 (예: ROWAN_LOVER)
     */
    private static Pattern tagPattern(String kind, String value) {
        return re("\\[" + S + "*" + kind + S + "*:" + S + "*" + value + S + "*\\]", Pattern.CASE_INSENSITIVE);
    }

    /**
     * [1-2] 서사에 태그가 있는지 판정
     *
     * 표준 모양이 아닌 형태로 감지되면 어떤 태그인지만 로그에 남긴다 (서사 본문은 남기지 않는다).
     */
    private static boolean hasTag(String narrative, Pattern pattern, String standard) {
        Matcher m = pattern.matcher(narrative);
        if (!m.find()) return false;
        if (!m.group().equals(standard)) LOG.info("Milestone tag {} was matched in a non-standard form", standard);
        return true;
    }

    /** [2] 마일스톤 태그 제거 후 JS trim 적용 */
    public String stripTags(String narrative) {
        return trim(MILESTONE_TAGS.matcher(narrative).replaceAll(""));
    }

    /**
     * [3] 마일스톤 효과 적용 (Rowan, Noa, Echo)
     *
     * Victor 사망 상태면 Rowan 호감도를 최소 300 으로 올리고, 호감도 임계값(Rowan 300, Noa 150/300) 첫 도달 시 마일스톤을 추가한다.
     * 마일스톤마다 서사 문구와 로그를 덧붙이고 일부는 다음 턴 주입 지침을 남긴다. Echo 공개 시 호감도를 최소 800 으로 맞춘다.
     * {@code newMilestones} 에는 호감도로 도달한 마일스톤이 추가되고,
     * {@code effectiveMilestones} 는 병합 전에 만든 (본 것 + 감지된 것) 스냅샷이다.
     */
    public void applyEffects(ObjectNode newGameStatus, StringBuilder narrativeText, JsonNode currentStatus, JsonNode profile,
                             List<String> seen, List<String> effectiveMilestones, List<String> newMilestones) {
        // Rowan: Victor 사망 / 호감도 300 마일스톤
        JsonNode prevRels = opt(currentStatus, "relationships");
        JsonNode prevRowanRel = findByIdOrName(prevRels, "rowan", ROWAN_NAME);
        JsonNode newRowanRel = findByIdOrName(newGameStatus.get("relationships"), "rowan", ROWAN_NAME);

        double prevRowanAffinity = prevRowanRel != null ? toNumber(opt(prevRowanRel, "affinity")) : 0;
        double newRowanAffinity = newRowanRel != null ? toNumber(opt(newRowanRel, "affinity")) : prevRowanAffinity;

        boolean isVictorKilledNow = newMilestones.contains("ROWAN_LOVER_DECEASED");
        boolean hasVictorKilledEver = effectiveMilestones.contains("ROWAN_LOVER_DECEASED");

        if (isVictorKilledNow || hasVictorKilledEver) {
            if (newRowanAffinity < 300) {
                newRowanAffinity = 300;
                if (newRowanRel != null) ((ObjectNode) newRowanRel).set("affinity", num(300));
            }
        }

        boolean reached300 = (prevRowanAffinity < 300 && newRowanAffinity >= 300 && !seen.contains("ROWAN_TRAGEDY_300"))
                || (isVictorKilledNow && !seen.contains("ROWAN_TRAGEDY_300"));

        if (reached300) {
            newMilestones.add("ROWAN_TRAGEDY_300");
            narrativeText.append("\n\n" + story.get("story.victor_news"));

            // 사망 소식만 남긴다 (Rowan의 대사는 두지 않는다)
            String logContent = span("text-yellow-400", story.get("story.victor_found_log"));
            appendToLastLog(newGameStatus, "<br/>" + logContent, logContent);
            addInjection(newGameStatus, story.get("story.victor_news_injection"));
        }

        if (newMilestones.contains("NOA_NAME_REVEALED")) {
            narrativeText.append("\n\n" + story.get("story.noa_name_revealed"));
            appendToLastLog(newGameStatus, "<br/>" + span("text-teal-400", story.get("story.noa_name_revealed_log")), span("text-teal-400", story.get("story.noa_name_revealed_log")));
        }
        if (newMilestones.contains("ROWAN_LOVER_DECEASED")) {
            narrativeText.append("\n\n" + story.get("story.victor_target_deceased"));
            appendToLastLog(newGameStatus, "<br/>" + span("text-red-400", story.get("story.victor_target_deceased_log")), span("text-red-400", story.get("story.victor_target_deceased_log")));
        }
        if (newMilestones.contains("ECHO_REVEALED")) {
            ArrayNode rels = (ArrayNode) newGameStatus.get("relationships");
            int echoIdx = -1;
            for (int i = 0; i < rels.size(); i++) {
                JsonNode r = rels.get(i);
                if (strictEq(get(r, "targetId"), "echo") || ECHO_NAME.matcher(str(get(r, "targetName"))).find()) { echoIdx = i; break; }
            }
            if (echoIdx != -1) {
                ObjectNode r = (ObjectNode) rels.get(echoIdx);
                if (toNumber(opt(r, "affinity")) < 800) r.set("affinity", num(800));
            } else {
                ObjectNode r = obj();
                r.put("targetId", "echo");
                r.put("targetName", CharacterNames.labelOf("echo", PromptLanguage.current()));
                r.put("affinity", 800);
                rels.add(r);
            }
            narrativeText.append("\n\n" + story.get("story.echo_critical_access"));
            String echoLog = "<br/>" + span("text-orange-400", story.get("story.echo_revealed_log"));
            appendToLastLog(newGameStatus, echoLog, echoLog);
        }
        if (newMilestones.contains("ECHO_ENCOUNTERED")) {
            String encounterLog = "<br/>" + span("text-orange-400", story.get("story.echo_encountered_log"));
            appendToLastLog(newGameStatus, encounterLog, encounterLog);
        }

        // Noa: 호감도 150 / 300 마일스톤
        JsonNode prevNoaRel = findByIdOrName(prevRels, "noa", NOA_NAME);
        JsonNode newNoaRel = findByIdOrName(newGameStatus.get("relationships"), "noa", NOA_NAME);
        double prevNoaAffinity = prevNoaRel != null ? toNumber(opt(prevNoaRel, "affinity")) : 0;
        double newNoaAffinity = newNoaRel != null ? toNumber(opt(newNoaRel, "affinity")) : prevNoaAffinity;

        boolean noaReached150 = prevNoaAffinity < 150 && newNoaAffinity >= 150 && !seen.contains("NOA_IDENTIFIED_150");
        boolean noaReached300 = prevNoaAffinity < 300 && newNoaAffinity >= 300 && !seen.contains("NOA_TIER_300");

        if (noaReached150) {
            newMilestones.add("NOA_IDENTIFIED_150");
            narrativeText.append("\n\n" + story.get("story.noa_identified"));
            appendToLastLog(newGameStatus, "<br/>" + span("text-teal-400", story.get("story.noa_identified_log")), span("text-teal-400", story.get("story.noa_identified_log")));
            addInjection(newGameStatus, story.get("story.noa_identified_injection"));
        }
        if (noaReached300) {
            newMilestones.add("NOA_TIER_300");
            narrativeText.append("\n\n" + story.get("story.noa_tier_alert"));
            appendToLastLog(newGameStatus, "<br/>" + span("text-teal-400", story.get("story.noa_tier_alert_log")), span("text-teal-400", story.get("story.noa_tier_alert_log")));
            addInjection(newGameStatus, story.get("story.noa_tier_alert_injection"));
        }
    }

    /** [3-1] 로그용 강조 문구 조립 (색 클래스와 굵은 글씨) */
    private static String span(String color, String text) {
        return "<span class=\"" + color + " font-bold\">" + text + "</span>";
    }

    /** [3-2] 문구에 보일 플레이어 이름 (이름이 없으면 기본 호칭) */
    private String shownName(JsonNode profile) {
        JsonNode name = opt(profile, "name");
        return truthy(name) ? story.shownName(str(name), profile) : story.get("story.default_player_name");
    }

    /** [4] 마지막 로그 항목 뒤에 덧붙이기 (로그가 비었으면 ifEmpty 를 새 항목으로 추가) */
    private static void appendToLastLog(ObjectNode status, String suffix, String ifEmpty) {
        ArrayNode log = (ArrayNode) status.get("narrativeLog");
        if (log.size() > 0) log.set(log.size() - 1, text(str(log.get(log.size() - 1)) + suffix));
        else log.add(ifEmpty);
    }

    /** [5] 다음 턴 서사 주입 지침 추가 (기존 지침이 있으면 빈 줄로 이어 붙임) */
    private static void addInjection(ObjectNode status, String news) {
        JsonNode existing = opt(status, "pendingNarrativeInjection");
        status.put("pendingNarrativeInjection", truthy(existing) ? str(existing) + "\n\n" + news : news);
    }

    /**
     * [6] 관계 목록에서 ID 또는 이름 패턴이 일치하는 첫 항목 조회
     *
     * @return 목록이 undefined 이거나 일치 항목이 없으면 null
     */
    private JsonNode findByIdOrName(JsonNode relationships, String id, Pattern namePattern) {
        if (undefined(relationships)) return null;
        for (JsonNode r : requireArray(relationships, "find")) {
            if (strictEq(get(r, "targetId"), id) || namePattern.matcher(str(get(r, "targetName"))).find()) return r;
        }
        return null;
    }
}
