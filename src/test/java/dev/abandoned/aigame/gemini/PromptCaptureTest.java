package dev.abandoned.aigame.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.gemini.support.PromptCapture;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/** 개발자 모드 요청 수집: 분해한 구성 요소를 이으면 실제 전송 텍스트와 같고, 수집 상태는 스레드마다 닫힌다. */
class PromptCaptureTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @AfterEach
    void close() { PromptCapture.clear(); }

    /** [1] 요청 contents 생성 (대화 기록 2건 + 마지막 사용자 메시지) */
    private static ArrayNode contents(String last) {
        return (ArrayNode) JSON.readTree("[{\"role\":\"user\",\"parts\":[{\"text\":\"안녕\"}]},{\"role\":\"model\",\"parts\":[{\"text\":\"응답\"}]},"
                + "{\"role\":\"user\",\"parts\":[{\"text\":" + JSON.writeValueAsString(last) + "}]}]");
    }

    /** [2] 구성 요소를 이으면 마지막 메시지 전체와 같다 (템플릿 문구 포함, 빈 값은 건너뜀) */
    @Test
    void componentsConcatenateToTheActualFinalMessage() {
        String last = "DYN[상태]MEM\n\n[ USER_INPUT ]\n문을 연다\n\n**리마인더**";
        List<PromptCapture.Part> parts = PromptCapture.narrativeParts("시스템", contents(last), List.of(
                new String[]{"DYNAMIC", "DYN[상태]"}, new String[]{"MEMORY", "MEM"}, new String[]{"OVERRIDE", ""}, new String[]{"USER_INPUT", "문을 연다"}));
        StringBuilder joined = new StringBuilder();
        for (PromptCapture.Part p : parts) if (p.content() == 2) joined.append(p.text());
        assertThat(joined.toString()).isEqualTo(last);
        assertThat(parts.stream().map(PromptCapture.Part::group)).containsExactly("SYSTEM", "HISTORY", "HISTORY", "DYNAMIC", "MEMORY", "TEMPLATE", "USER_INPUT", "TEMPLATE");
        assertThat(parts.get(0).content()).isEqualTo(PromptCapture.SYSTEM);
    }

    /** [3] 변수 값을 순서대로 찾지 못하면 마지막 메시지를 통째로 하나로 둔다 */
    @Test
    void anUnlocatableValueFallsBackToOneWholePart() {
        List<PromptCapture.Part> parts = PromptCapture.narrativeParts("시스템", contents("본문만 있다"), java.util.Collections.singletonList(new String[]{"DYNAMIC", "없는 값"}));
        assertThat(parts.get(parts.size() - 1).group()).isEqualTo("MESSAGE");
        assertThat(parts.get(parts.size() - 1).text()).isEqualTo("본문만 있다");
    }

    /** [4] 수집 중이 아니면 기록하지 않고, 같은 패스는 마지막 것으로 대체하며, drain 뒤에는 비어 있다 */
    @Test
    void captureOnlyWhileActiveAndReplacesTheSamePass() {
        PromptCapture.add(new PromptCapture.Pass(1, "m", false, List.of()));
        assertThat(PromptCapture.drain()).isEmpty();

        PromptCapture.start();
        assertThat(PromptCapture.active()).isTrue();
        PromptCapture.add(new PromptCapture.Pass(2, "a", false, List.of()));
        PromptCapture.add(new PromptCapture.Pass(2, "b", true, List.of()));
        PromptCapture.add(new PromptCapture.Pass(1, "c", false, List.of()));
        List<PromptCapture.Pass> drained = PromptCapture.drain();
        assertThat(drained).extracting(PromptCapture.Pass::model).containsExactlyInAnyOrder("b", "c");
        assertThat(PromptCapture.drain()).isEmpty();
    }

    /** [5] clear 후에는 수집 중이 아니고, 다른 스레드에는 영향이 없다 */
    @Test
    void clearClosesTheCollectorAndThreadsAreIsolated() throws Exception {
        PromptCapture.start();
        boolean[] other = new boolean[1];
        Thread t = new Thread(() -> other[0] = PromptCapture.active());
        t.start();
        t.join();
        assertThat(other[0]).isFalse();
        PromptCapture.clear();
        assertThat(PromptCapture.active()).isFalse();
    }
}
