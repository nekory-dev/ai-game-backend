package dev.abandoned.aigame.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.gemini.exception.GeminiApiException;
import dev.abandoned.aigame.gemini.exception.GeminiFailure;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** GeminiFailure 의 예외 분류 검증: 상태 코드와 응답 코드 매핑. */
class GeminiFailureTest {

    /** [1] 400 으로 보고된 잘못된 키 오류는 GEMINI_AUTH(502)로 분류 */
    @Test
    void aBadKeyReportedAs400IsStillAnAuthProblem() {
        var f = GeminiFailure.of(new GeminiApiException(400, "API key not valid. Please pass a valid API key."));
        assertThat(f.code()).isEqualTo("GEMINI_AUTH");
        assertThat(f.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    /** [2] 예외로 감싸진 원인 체인 안의 타임아웃도 GEMINI_TIMEOUT(504)로 분류 */
    @Test
    void timeoutsAreFoundThroughWrappedCauses() {
        var f = GeminiFailure.of(new RuntimeException("wrapper", new RuntimeException("API Timeout")));
        assertThat(f.status()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(f.code()).isEqualTo("GEMINI_TIMEOUT");
    }

    /** [3] Gemini 와 무관한 예외는 null 반환 */
    @Test
    void otherErrorsAreNotGeminiProblems() {
        assertThat(GeminiFailure.of(new IllegalStateException("Cannot read properties of undefined"))).isNull();
    }

    /** [4] 이용자 키 문맥에서 키 오류와 한도, 결제, 모델 접근 문제는 전용 코드로 분류하고 401, 403 은 주지 않는다 */
    @Test
    void ownKeyProblemsGetTheirOwnCodes() {
        record Case(int status, String message, String code, HttpStatus http) {}
        for (var c : new Case[]{
                new Case(401, "unauthorized", "OWN_KEY_INVALID", HttpStatus.BAD_REQUEST),
                new Case(403, "PERMISSION_DENIED", "OWN_KEY_INVALID", HttpStatus.BAD_REQUEST),
                new Case(400, "API key not valid. Please pass a valid API key.", "OWN_KEY_INVALID", HttpStatus.BAD_REQUEST),
                new Case(402, "billing", "OWN_KEY_BILLING", HttpStatus.PAYMENT_REQUIRED),
                new Case(429, "quota", "OWN_KEY_RATE_LIMIT", HttpStatus.TOO_MANY_REQUESTS),
                new Case(404, "model not found", "OWN_KEY_MODEL", HttpStatus.BAD_REQUEST)}) {
            var f = GeminiFailure.of(new GeminiApiException(c.status(), c.message()), true);
            assertThat(f.code()).as("status %d", c.status()).isEqualTo(c.code());
            assertThat(f.status()).isEqualTo(c.http());
            assertThat(f.status().value()).isNotIn(401, 403);
            assertThat(f.message()).doesNotContain("서버의");
        }
    }

    /** [5] 이용자 키 문맥에서도 혼잡과 타임아웃은 기존 코드로 분류한다 (키 문제가 아님) */
    @Test
    void ownKeyContextKeepsTheGenericCodesForOutages() {
        assertThat(GeminiFailure.of(new GeminiApiException(503, "overloaded"), true).code()).isEqualTo("GEMINI_UNAVAILABLE");
        assertThat(GeminiFailure.of(new RuntimeException("API Timeout"), true).code()).isEqualTo("GEMINI_TIMEOUT");
        assertThat(GeminiFailure.of(new IllegalStateException("x"), true)).isNull();
    }

    /** [6] 서비스 키 문맥은 기존 매핑 그대로다 */
    @Test
    void serverKeyContextIsUnchanged() {
        assertThat(GeminiFailure.of(new GeminiApiException(403, "denied"), false).code()).isEqualTo("GEMINI_AUTH");
    }
}
