package dev.abandoned.aigame.gemini.support;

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
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;

/** Gemini 서비스 공용 순수 헬퍼: 요청/응답 가공, 채팅 히스토리 정제 규칙. */
public final class GeminiPayloads {
    private GeminiPayloads() {}

    /** [1] 요청 플래그 조회 (JS 동작 재현: 필드가 없으면 false 노드) */
    public static JsonNode flag(JsonNode body, String key) {
        JsonNode n = body.path(key);
        return n.isMissingNode() ? BooleanNode.FALSE : n;
    }

    /** [2] 마일스톤 배열에서 문자열 항목만 추출 (배열이 아니면 빈 목록) */
    public static List<String> milestones(JsonNode n) {
        List<String> l = new ArrayList<>();
        if (n != null && n.isArray()) for (JsonNode e : n) if (e.isString()) l.add(e.stringValue());
        return l;
    }

    /** [3] 플래그 활성 판정 (JS truthy 기준) */
    public static boolean on(JsonNode flag) { return truthy(flag); }

    /**
     * [4] 사고/답변 파트별 텍스트 결합
     *
     * @param thought true 면 사고 파트, false 면 답변 파트만 대상
     * @param sep 파트 구분자
     * @return JS trim 적용한 결합 문자열
     */
    public static String joinText(List<GeminiGateway.ResponsePart> parts, boolean thought, String sep) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (GeminiGateway.ResponsePart p : parts) {
            if (p.thought() != thought) continue;
            if (!first) sb.append(sep);
            first = false;
            if (p.text() != null) sb.append(p.text());
        }
        return trim(sb.toString());
    }

    /**
     * [5] SDK {@code response.text} 재현 (사고 파트 제외한 텍스트 결합)
     *
     * @return 후보/파트/텍스트가 없으면 null (JS undefined 대응)
     */
    public static String responseText(GeminiGateway.Response r) {
        if (!r.candidatesPresent() || !r.firstCandidate() || r.parts() == null || r.parts().isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        for (GeminiGateway.ResponsePart p : r.parts()) {
            if (p.text() == null || p.thought()) continue;
            any = true;
            sb.append(p.text());
        }
        return any ? sb.toString() : null;
    }

    /**
     * [6] 첫 후보의 파트 목록 조회
     *
     * JS 동작 재현 (원본이 던지던 TypeError 메시지를 그대로 사용).
     *
     * @param what 후보 필드가 없을 때 던질 예외 메시지
     * @throws RuntimeException 후보 필드가 없을 때 발생
     * @throws JsTypeError 후보가 비었거나 파트가 없을 때 발생
     */
    public static List<GeminiGateway.ResponsePart> candidateParts(GeminiGateway.Response r, String what) {
        if (!r.candidatesPresent()) throw new RuntimeException(what);
        if (!r.firstCandidate()) throw new JsTypeError("Cannot read properties of undefined (reading 'content')");
        if (r.parts() == null) throw new JsTypeError("Cannot read properties of undefined (reading 'filter')");
        return r.parts();
    }

    /** [7] 토큰 사용량 JSON 구성 (null 항목 생략, 사고 토큰은 추정/역산값, 캐시 토큰은 없으면 0) */
    public static ObjectNode usageNode(GeminiGateway.Usage u, String thinkingText) {
        ObjectNode o = obj();
        if (u.promptTokenCount() != null) o.put("promptTokenCount", u.promptTokenCount());
        if (u.candidatesTokenCount() != null) o.put("candidatesTokenCount", u.candidatesTokenCount());
        o.put("thoughtTokenCount", GeminiText.thoughtTokens(u, thinkingText));
        if (u.totalTokenCount() != null) o.put("totalTokenCount", u.totalTokenCount());
        o.put("cachedContentTokenCount", u.cachedContentTokenCount() == null ? 0 : u.cachedContentTokenCount());
        if (u.elapsedMs() != null) o.put("elapsedMs", u.elapsedMs());
        return o;
    }

    /** [8] 키 두 개짜리 객체 구성 (값이 undefined 이면 키 생략) */
    public static ObjectNode pair(String a, JsonNode av, String b, JsonNode bv) {
        ObjectNode o = obj();
        put(o, a, av);
        put(o, b, bv);
        return o;
    }

    /**
     * [9] 히스토리 content 유효성 판정
     *
     * JS 동작 재현 (SDK isValidContent 대응): parts 가 비었거나 빈 객체 파트가 있으면 무효, null 파트는 TypeError.
     */
    public static boolean isValidContent(JsonNode content) {
        JsonNode parts = get(content, "parts");
        if (undefined(parts) || !parts.isArray() || parts.size() == 0) return false;
        for (JsonNode part : parts) {
            if (undefined(part)) return false;
            if (part.isNull()) throw new JsTypeError("Cannot convert undefined or null to object");
            if (part.isObject() && part.size() == 0) return false;
        }
        return true;
    }

    /**
     * [10] 히스토리 정제 후 사용자 메시지를 붙인 contents 구성
     *
     * JS 동작 재현 (SDK 의 curated history 규칙): 연속된 model 출력 중 무효가 있으면 그 묶음을 버리고 직전 user 입력도 함께 제거.
     *
     * @param history 클라이언트 히스토리 (undefined 허용)
     * @param message 이번 사용자 메시지
     * @throws JsTypeError 히스토리가 배열이 아닐 때 발생
     * @throws RuntimeException role 이 user/model 이 아닐 때 발생
     */
    public static ArrayNode contentsFor(JsonNode history, String message) {
        List<JsonNode> comprehensive = new ArrayList<>();
        if (!undefined(history)) {
            if (!history.isArray()) throw new JsTypeError("Cannot read properties of " + (history.isNull() ? "null" : "a non-array") + " (reading 'length')");
            history.forEach(comprehensive::add);
        }
        for (JsonNode c : comprehensive) {
            JsonNode role = get(c, "role");
            if (!strictEq(role, "user") && !strictEq(role, "model")) throw new RuntimeException("Role must be user or model, but got " + str(role) + ".");
        }

        List<JsonNode> curated = new ArrayList<>();
        int i = 0, length = comprehensive.size();
        while (i < length) {
            if (strictEq(get(comprehensive.get(i), "role"), "user")) {
                curated.add(comprehensive.get(i));
                i++;
            } else {
                List<JsonNode> modelOutput = new ArrayList<>();
                boolean valid = true;
                while (i < length && strictEq(get(comprehensive.get(i), "role"), "model")) {
                    modelOutput.add(comprehensive.get(i));
                    if (valid && !isValidContent(comprehensive.get(i))) valid = false;
                    i++;
                }
                if (valid) curated.addAll(modelOutput);
                else if (!curated.isEmpty()) curated.remove(curated.size() - 1);
            }
        }

        ArrayNode contents = F.arrayNode();
        curated.forEach(contents::add);
        contents.add(userContent(message));
        return contents;
    }

    /** [11] user 역할 단일 텍스트 content 구성 */
    public static ObjectNode userContent(String message) {
        ObjectNode part = obj();
        part.put("text", message);
        ObjectNode c = obj();
        c.put("role", "user");
        c.putArray("parts").add(part);
        return c;
    }

    /** [12] 사용자 메시지 한 건짜리 contents 배열 구성 */
    public static ArrayNode single(String message) {
        ArrayNode a = F.arrayNode();
        a.add(userContent(message));
        return a;
    }

    /** [13] 문자열 목록의 JSON 배열 변환 */
    public static ArrayNode stringArray(List<String> l) {
        ArrayNode a = F.arrayNode();
        l.forEach(a::add);
        return a;
    }
}
