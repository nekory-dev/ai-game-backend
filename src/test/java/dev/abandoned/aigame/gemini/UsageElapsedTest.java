package dev.abandoned.aigame.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.gemini.gateway.GeminiGateway.Usage;
import dev.abandoned.aigame.gemini.support.GeminiPayloads;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class UsageElapsedTest {

    @Test
    void 측정값이_있으면_사용량_JSON에_소요시간이_들어간다() {
        ObjectNode n = GeminiPayloads.usageNode(new Usage(100, 50, 150, 40, 8123L), "");
        assertThat(n.path("elapsedMs").asLong()).isEqualTo(8123L);
    }

    @Test
    void 측정하지_않은_사용량에는_소요시간_항목이_없다() {
        ObjectNode n = GeminiPayloads.usageNode(new Usage(100, 50, 150, 40), "");
        assertThat(n.has("elapsedMs")).isFalse();
    }
}
