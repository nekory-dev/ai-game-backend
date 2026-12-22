package dev.abandoned.aigame.common;

import dev.abandoned.aigame.ui.UiTextService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 모든 오류 응답을 Node 서버와 같은 {"error": "..."} 형태로 통일하는 전역 예외 처리기. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final UiTextService texts;

    public ApiExceptionHandler(UiTextService texts) {
        this.texts = texts;
    }

    /** 상태 코드와 메시지로 {"error": message} 응답 생성 */
    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    /**
     * [1] ApiException 응답 변환
     *
     * code 가 있으면 {"error", "code"}, 없으면 {"error"} 로 반환.
     */
    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, String>> api(ApiException e, HttpServletRequest request) {
        String message = e.key() == null ? e.getMessage() : ErrorTexts.text(requestLanguage(request), e.key(), e.args());
        if (e.code() != null) return ResponseEntity.status(e.status()).body(Map.of("error", message, "code", e.code()));
        return error(e.status(), message);
    }

    /**
     * [1-1] 요청 언어 결정: X-Lang 헤더(화면이 고른 언어), 없으면 Accept-Language 의 첫 언어. 지원하지 않거나 닫힌 언어는 기본 언어.
     */
    private String requestLanguage(HttpServletRequest request) {
        String lang = request.getHeader("X-Lang");
        if (lang == null || lang.isBlank()) {
            String accept = request.getHeader("Accept-Language");
            if (accept != null && !accept.isBlank()) {
                lang = accept.split(",")[0].trim();
                int semicolon = lang.indexOf(';');
                if (semicolon > 0) lang = lang.substring(0, semicolon);
            }
        }
        return texts.resolve(lang);
    }

    /**
     * [2] 입력 검증 실패 400 변환
     *
     * 필드 오류를 "필드: 메시지" 로 세미콜론 연결, 오류 목록이 비면 "Invalid input." 반환.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, String>> validation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return error(HttpStatus.BAD_REQUEST, msg.isEmpty() ? "Invalid input." : msg);
    }

    /**
     * [3] 본문 파싱 실패 처리
     *
     * 원인 사슬에 PayloadTooLargeException 이 있으면 413, 그 외 400 "Invalid JSON." 반환.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PayloadTooLargeException) return error(HttpStatus.CONTENT_TOO_LARGE, "Payload too large.");
            if (t.getCause() == t) break;
        }
        return error(HttpStatus.BAD_REQUEST, "Invalid JSON.");
    }

    /** [4] 본문 크기 초과 413 변환 */
    @ExceptionHandler(PayloadTooLargeException.class)
    ResponseEntity<Map<String, String>> tooLarge(PayloadTooLargeException e) {
        return error(HttpStatus.CONTENT_TOO_LARGE, "Payload too large.");
    }

    /** [5] 지원하지 않는 Content-Type 400 변환 (JSON 만 허용) */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, String>> mediaType(HttpMediaTypeNotSupportedException e) {
        return error(HttpStatus.BAD_REQUEST, "Content-Type must be application/json.");
    }

    /** [6] 없는 경로 또는 허용되지 않은 메서드를 404 "Not found." 로 통일 */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class, HttpRequestMethodNotSupportedException.class})
    ResponseEntity<Map<String, String>> notFound(Exception e) {
        return error(HttpStatus.NOT_FOUND, "Not found.");
    }

    /**
     * [7] 미처리 예외 최종 처리
     *
     * 원인 사슬에 PayloadTooLargeException 이 있으면 413. 그 외는 로그만 남기고 500 (상세 내용은 응답에 노출 금지).
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> unhandled(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PayloadTooLargeException) return error(HttpStatus.CONTENT_TOO_LARGE, "Payload too large.");
            if (t.getCause() == t) break;
        }
        log.error("Unhandled error", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error.");
    }
}
