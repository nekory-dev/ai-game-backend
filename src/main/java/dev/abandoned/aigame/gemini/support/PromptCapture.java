package dev.abandoned.aigame.gemini.support;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/**
 * 개발자 계정 턴에서 모델에 실제로 보낸 요청 텍스트를 수집하는 부수 채널.
 * 요청 조립 결과에는 영향을 주지 않는다 (골든 테스트 대상 아님). 요청 스레드 단위로 켜고, 반드시 {@link #clear()} 로 닫는다.
 */
public final class PromptCapture {

    /** 시스템 지침 구성 요소의 content 번호 */
    public static final int SYSTEM = -1;

    /**
     * 요청 구성 요소 하나.
     *
     * @param group   구성 요소 이름 (SYSTEM, HISTORY, DYNAMIC 등)
     * @param content 속한 contents 항목 번호 (시스템 지침은 {@link #SYSTEM})
     * @param role    user | model | system
     * @param text    원문
     */
    public record Part(String group, int content, String role, String text) {}

    /** 한 번의 모델 호출에 들어간 전체 텍스트. cacheUsed 면 시스템 지침은 캐시에서 읽히고 여기에는 재생성한 본문을 담는다. */
    public record Pass(int pass, String model, boolean cacheUsed, List<Part> parts) {}

    private static final ThreadLocal<List<Pass>> HOLDER = new ThreadLocal<>();

    private PromptCapture() {}

    /** [1] 현재 스레드의 수집 시작 */
    public static void start() { HOLDER.set(new ArrayList<>()); }

    /** [2] 수집 중인지 확인 */
    public static boolean active() { return HOLDER.get() != null; }

    /** [3] 수집 종료 (요청 스레드 마지막에 반드시 호출) */
    public static void clear() { HOLDER.remove(); }

    /** [4] 호출 1건 기록 (수집 중이 아니면 무시, 같은 패스는 마지막 것으로 대체) */
    public static void add(Pass pass) {
        List<Pass> list = HOLDER.get();
        if (list == null) return;
        list.removeIf(p -> p.pass() == pass.pass());
        list.add(pass);
    }

    /** [5] 수집분을 꺼내고 비운다 (수집 중이 아니면 빈 목록) */
    public static List<Pass> drain() {
        List<Pass> list = HOLDER.get();
        if (list == null) return List.of();
        List<Pass> out = new ArrayList<>(list);
        list.clear();
        return out;
    }

    /**
     * [6] contents 한 항목의 텍스트 파트 이어붙이기
     */
    public static String textOf(JsonNode content) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode p : content.path("parts")) if (p.has("text")) sb.append(p.path("text").asString(""));
        return sb.toString();
    }

    /**
     * [7] 서사 패스 요청을 구성 요소로 분해
     *
     * 마지막 contents 항목(렌더링된 사용자 메시지)은 템플릿 변수 값이 나타나는 위치를 기준으로 쪼갠다.
     * 모든 구성 요소를 순서대로 이으면 실제 전송 텍스트와 같다. 값이 위치 순서대로 발견되지 않으면 통째로 하나로 둔다.
     *
     * @param system  시스템 지침 본문 (캐시 사용 시 재생성한 본문)
     * @param labeled 템플릿 변수 (이름, 값) 를 템플릿 등장 순서대로
     */
    public static List<Part> narrativeParts(String system, ArrayNode contents, List<String[]> labeled) {
        List<Part> parts = new ArrayList<>();
        parts.add(new Part("SYSTEM", SYSTEM, "system", system));
        int last = contents.size() - 1;
        for (int i = 0; i < last; i++) {
            JsonNode c = contents.get(i);
            parts.add(new Part("HISTORY", i, c.path("role").asString("user"), textOf(c)));
        }
        if (last < 0) return parts;
        String role = contents.get(last).path("role").asString("user");
        String full = textOf(contents.get(last));
        int cursor = 0;
        List<Part> tail = new ArrayList<>();
        for (String[] kv : labeled) {
            String value = kv[1];
            if (value == null || value.isEmpty()) continue;
            int at = full.indexOf(value, cursor);
            if (at < 0) { tail = null; break; }
            if (at > cursor) tail.add(new Part("TEMPLATE", last, role, full.substring(cursor, at)));
            tail.add(new Part(kv[0], last, role, value));
            cursor = at + value.length();
        }
        if (tail == null) {
            parts.add(new Part("MESSAGE", last, role, full));
        } else {
            if (cursor < full.length()) tail.add(new Part("TEMPLATE", last, role, full.substring(cursor)));
            parts.addAll(tail);
        }
        return parts;
    }

    /**
     * [8] 상태 패스 요청을 구성 요소로 분해 (시스템 지침 + 단일 사용자 메시지)
     */
    public static List<Part> statusParts(String system, String context) {
        List<Part> parts = new ArrayList<>();
        parts.add(new Part("SYSTEM", SYSTEM, "system", system));
        parts.add(new Part("STATUS_CONTEXT", 0, "user", context));
        return parts;
    }
}
