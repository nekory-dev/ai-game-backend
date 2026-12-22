package dev.abandoned.aigame.gemini.exception;

/** Gemini API 호출 오류. {@code status} 는 업스트림 HTTP 상태 코드 (알 수 없으면 0). */
public class GeminiApiException extends RuntimeException {
    private final int status;

    public GeminiApiException(int status, String message) { super(message); this.status = status; }
    public GeminiApiException(int status, String message, Throwable cause) { super(message, cause); this.status = status; }

    public int status() { return status; }
}
