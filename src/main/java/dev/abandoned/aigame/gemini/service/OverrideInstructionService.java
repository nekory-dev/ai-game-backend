package dev.abandoned.aigame.gemini.service;

import static dev.abandoned.aigame.gemini.support.JsValue.*;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.PromptLanguage;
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
import dev.abandoned.aigame.gemini.template.GeminiTemplates;
import org.springframework.stereotype.Service;

/**
 * 호감도와 사이버웨어 표식으로 Rowan/Noa 오버라이드 지침 템플릿을 선택.
 *
 * Rowan/Noa 호감도가 높을 때 서사 턴에 덧붙는 숨은 "시스템 오버라이드" 지침 산출 명세
 * (RW.X./NO.X. 프로토콜 장악, 역해킹, 해제).
 */
@Service
public class OverrideInstructionService {

    /** 현재 상태에 해당하지 않는 지침은 "" */
    public record Overrides(String rowanOverride, String noaOverride, String rowanDeactivation, String noaDeactivation) {}

    private final GeminiTemplates templates;

    public OverrideInstructionService(GeminiTemplates templates) { this.templates = templates; }

    private static final String ROWAN_ACTIVE_MARK = "RW.X.";
    private static final String NOA_ACTIVE_MARK = "NO.X.";

    /**
     * [1] 사이버웨어 값의 표식 포함 여부 판정
     *
     * JS 동작 재현 (문자열이면 부분 문자열, 배열이면 includes, 그 외 truthy 값은 TypeError).
     *
     * @throws JsTypeError 문자열/배열이 아닌 truthy 값일 때 발생
     */
    private static boolean cyberwareIncludes(JsonNode cyberware, String mark) {
        if (!truthy(cyberware)) return false;
        if (cyberware.isString()) return cyberware.stringValue().contains(mark);
        if (cyberware.isArray()) return includes(cyberware, text(mark));
        throw new JsTypeError("currentStatus.cyberware?.includes is not a function");
    }

    /**
     * [2] 관계 목록에서 이름 또는 ID 가 일치하는 첫 항목 조회
     *
     * @return 없으면 null
     */
    private JsonNode findRelationship(JsonNode relationships, String name, String id) {
        for (JsonNode r : requireArray(relationships, "find")) {
            if (strictEq(get(r, "targetName"), name) || strictEq(get(r, "targetId"), id)) return r;
        }
        return null;
    }

    /**
     * [3] 오버라이드/해제 지침 산출
     *
     * 호감도 1000 이상 또는 사이버웨어 표식(RW.X./NO.X.)이면 활성 상태로 보고 해제 지침, 활성이 아니면서 호감도 800 이상이면 오버라이드 지침 선택.
     * 상대가 이미 활성이면 역해킹 변형 템플릿 사용.
     *
     * @throws JsTypeError relationships 가 배열이 아니거나 currentStatus 가 없을 때 발생
     */
    public Overrides compute(JsonNode currentStatus) {
        JsonNode statusRelationships = get(currentStatus, "relationships");
        JsonNode rowanRel = findRelationship(statusRelationships, CharacterNames.nameOf("rowan", PromptLanguage.current()), "rowan");
        JsonNode rowanAffinity = rowanRel != null ? get(rowanRel, "affinity") : num(0);
        JsonNode noaRel = findRelationship(statusRelationships, CharacterNames.nameOf("noa", PromptLanguage.current()), "noa");
        JsonNode noaAffinity = noaRel != null ? get(noaRel, "affinity") : num(0);

        boolean isRowanActive = cyberwareIncludes(opt(currentStatus, "cyberware"), ROWAN_ACTIVE_MARK) || toNumber(rowanAffinity) >= 1000;
        boolean isNoaActive = cyberwareIncludes(opt(currentStatus, "cyberware"), NOA_ACTIVE_MARK) || toNumber(noaAffinity) >= 1000;

        String rowanOverride = "";
        if (toNumber(rowanAffinity) >= 800 && !isRowanActive) {
            rowanOverride = templates.raw(isNoaActive ? "rowan-override-counter-hack" : "rowan-override");
        }
        String noaOverride = "";
        if (toNumber(noaAffinity) >= 800 && !isNoaActive) {
            noaOverride = templates.raw(isRowanActive ? "noa-override-counter-hack" : "noa-override");
        }
        String rowanDeactivation = isRowanActive ? templates.raw("rowan-deactivation") : "";
        String noaDeactivation = isNoaActive ? templates.raw("noa-deactivation") : "";
        return new Overrides(rowanOverride, noaOverride, rowanDeactivation, noaDeactivation);
    }
}
