package dev.abandoned.aigame.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 스프링 테스트에서 실제 Gemini 게이트웨이를 {@link FakeGeminiGateway} 로 대체. 테스트 클래스에 {@code @Import} 로 사용. */
@TestConfiguration
public class FakeGeminiConfig {

    /** [1] @Primary 가짜 게이트웨이 빈 등록 */
    @Bean
    @Primary
    FakeGeminiGateway fakeGemini() {
        return new FakeGeminiGateway();
    }
}
