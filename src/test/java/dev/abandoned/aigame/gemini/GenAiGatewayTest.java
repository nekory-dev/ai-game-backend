package dev.abandoned.aigame.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.config.ApiKeyResolver;
import dev.abandoned.aigame.gemini.gateway.GenAiGateway;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** GenAiGateway 중 네트워크가 필요 없는 동작 검증 (SDK 요청 호환성은 GeminiGoldenTest 담당). */
class GenAiGatewayTest {
    /** [1] API 키가 없으면 원본과 같은 메시지로 예외 발생 */
    @Test
    void missingKeyGivesTheOriginalMessage() {
        GenAiGateway gateway = new GenAiGateway(new ApiKeyResolver() { @Override public Optional<String> geminiKey() { return Optional.empty(); } });
        assertThatThrownBy(() -> gateway.embed("m", "x")).hasMessageStartingWith("API Key is missing or invalid. Please check your .env file");
    }
}
