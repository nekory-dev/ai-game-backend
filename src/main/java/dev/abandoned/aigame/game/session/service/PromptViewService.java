package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameMessageId;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.game.session.repository.TurnPromptStore;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.gemini.support.PromptCapture;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 개발자 모드 요청 원문 뷰: 저장된 모델 요청 텍스트를 구성 요소별로 돌려주고 입력 토큰을 직접 센다.
 * 직접 센 값은 비용 계산에 쓰는 응답 usage 와 독립이며, 둘을 비교해 비용 계산을 검증한다.
 */
@Service
public class PromptViewService {
    /** 직접 센 토큰과 청구 토큰의 허용 오차(%) */
    static final double WARN_PERCENT = 2.0;
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GameSessionService sessions;
    private final GameMessageRepository messages;
    private final TurnPromptStore store;
    private final GeminiGateway gateway;

    public PromptViewService(GameSessionService sessions, GameMessageRepository messages, TurnPromptStore store, GeminiGateway gateway) {
        this.sessions = sessions;
        this.messages = messages;
        this.store = store;
        this.gateway = gateway;
    }

    /** 화면 표시 단위: 같은 그룹이 이어진 구성 요소를 하나로 합친 것 */
    record Item(String group, int entries, String text, List<PromptCapture.Part> parts) {}

    /**
     * [1] 메시지 하나의 요청 원문과 토큰 비교 조회
     *
     * 직접 센 토큰은 첫 조회 때 계산해 저장하고 이후에는 저장값을 쓴다.
     *
     * @throws ApiException 본인 세션이 아니거나 저장된 기록이 없으면 404
     */
    public ObjectNode view(long userId, String sessionId, int seq) {
        sessions.load(userId, sessionId);
        List<TurnPromptStore.Stored> stored = store.find(sessionId, seq);
        if (stored.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        JsonNode usage = messages.findById(new GameMessageId(sessionId, seq)).map(PromptViewService::usageOf).orElse(F.objectNode());

        ObjectNode out = F.objectNode();
        out.put("seq", seq);
        ArrayNode passes = out.putArray("passes");
        for (TurnPromptStore.Stored s : stored) passes.add(pass(sessionId, seq, s, usage));
        return out;
    }

    /** [2] 패스 하나의 응답 노드 조립 */
    private ObjectNode pass(String sessionId, int seq, TurnPromptStore.Stored s, JsonNode usage) {
        List<Item> items = items(s.parts());
        JsonNode counted = s.countedJson() != null ? parse(s.countedJson()) : null;
        if (counted == null) {
            counted = count(s, items);
            if (counted.path("total").isInt()) store.saveCounted(sessionId, seq, s.pass(), counted.toString());   // 실패한 계산은 저장하지 않아 다음 조회에서 다시 시도
        }

        ObjectNode n = F.objectNode();
        n.put("pass", s.pass());
        n.put("model", s.model());
        n.put("cacheUsed", s.cacheUsed());
        ArrayNode list = n.putArray("items");
        int chars = 0;
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            ObjectNode o = list.addObject();
            o.put("group", it.group());
            o.put("entries", it.entries());
            o.put("chars", it.text().length());
            o.put("text", it.text());
            JsonNode t = counted.path("items").path(i);
            if (t.isInt()) o.put("tokens", t.asInt()); else o.putNull("tokens");
            chars += it.text().length();
        }
        n.put("chars", chars);

        Integer total = counted.path("total").isInt() ? counted.path("total").asInt() : null;
        JsonNode passUsage = usage.path(s.pass() == 1 ? "pass1" : "pass2");
        Integer billed = passUsage.path("input").isInt() ? passUsage.path("input").asInt() : null;
        if (total != null) n.put("countedTokens", total); else n.putNull("countedTokens");
        if (billed != null) n.put("billedTokens", billed); else n.putNull("billedTokens");
        n.put("billedCachedTokens", passUsage.path("cached").asInt(0));
        n.put("verdict", verdict(total, billed));
        if (total != null && billed != null && billed > 0) n.put("diffPercent", Math.round(Math.abs(total - billed) * 1000d / billed) / 10d);
        else n.putNull("diffPercent");
        return n;
    }

    /**
     * [3] 직접 센 토큰 판정 (OK / WARN / UNKNOWN)
     */
    static String verdict(Integer counted, Integer billed) {
        if (counted == null || billed == null || billed <= 0) return "UNKNOWN";
        return Math.abs(counted - billed) * 100d / billed > WARN_PERCENT ? "WARN" : "OK";
    }

    /**
     * [4] 구성 요소 병합: 같은 그룹이 연속하면 하나로 묶는다 (대화 기록, 오버라이드 등)
     */
    static List<Item> items(List<PromptCapture.Part> parts) {
        List<Item> out = new ArrayList<>();
        List<PromptCapture.Part> run = new ArrayList<>();
        for (PromptCapture.Part p : parts) {
            if (!run.isEmpty() && !run.get(0).group().equals(p.group())) { out.add(item(run)); run = new ArrayList<>(); }
            run.add(p);
        }
        if (!run.isEmpty()) out.add(item(run));
        return out;
    }

    private static Item item(List<PromptCapture.Part> run) {
        String group = run.get(0).group();
        StringBuilder sb = new StringBuilder();
        for (PromptCapture.Part p : run) {
            if (group.equals("HISTORY")) sb.append("[").append(p.role().toUpperCase()).append("]\n");
            sb.append(p.text());
            if (group.equals("HISTORY")) sb.append("\n\n");
        }
        return new Item(group, run.size(), sb.toString(), List.copyOf(run));
    }

    /**
     * [5] 입력 토큰 직접 계산 (전체 요청 1회 + 구성 요소별 1회)
     *
     * 전체 값은 실제 요청 구조(시스템 지침 + contents 항목별 역할)를 그대로 복원해 센다. 계산 실패는 null.
     */
    private ObjectNode count(TurnPromptStore.Stored s, List<Item> items) {
        ObjectNode out = F.objectNode();
        String system = null;
        List<PromptCapture.Part> body = new ArrayList<>();
        for (PromptCapture.Part p : s.parts()) {
            if (p.content() == PromptCapture.SYSTEM) system = system == null ? p.text() : system + p.text();
            else body.add(p);
        }
        Integer total = gateway.countTokens(s.model(), contentsOf(body), system);
        if (total != null) out.put("total", total); else out.putNull("total");
        ArrayNode each = out.putArray("items");
        for (Item it : items) {
            Integer t = gateway.countTokens(s.model(), single(it.parts().get(0).group().equals("SYSTEM") ? it.text() : textOnly(it)), null);
            if (t != null) each.add(t); else each.addNull();
        }
        return out;
    }

    /** [6] 역할별 contents 복원 (같은 content 번호는 한 항목) */
    static ArrayNode contentsOf(List<PromptCapture.Part> body) {
        ArrayNode contents = F.arrayNode();
        int current = Integer.MIN_VALUE;
        StringBuilder text = null;
        String role = "user";
        for (PromptCapture.Part p : body) {
            if (p.content() != current) {
                if (text != null) addContent(contents, role, text.toString());
                current = p.content();
                role = p.role();
                text = new StringBuilder();
            }
            text.append(p.text());
        }
        if (text != null) addContent(contents, role, text.toString());
        return contents;
    }

    private static String textOnly(Item it) {
        StringBuilder sb = new StringBuilder();
        for (PromptCapture.Part p : it.parts()) sb.append(p.text());
        return sb.toString();
    }

    private static ArrayNode single(String text) {
        ArrayNode a = F.arrayNode();
        addContent(a, "user", text);
        return a;
    }

    private static void addContent(ArrayNode contents, String role, String text) {
        ObjectNode c = contents.addObject();
        c.put("role", role);
        c.putArray("parts").addObject().put("text", text);
    }

    private static JsonNode usageOf(GameMessage m) {
        return m.getUsageInfo() == null ? F.objectNode() : parse(m.getUsageInfo());
    }

    private static JsonNode parse(String json) {
        try {
            return JSON.readTree(json);
        } catch (RuntimeException e) {
            return F.objectNode();
        }
    }
}
