package dev.abandoned.aigame.common;

import java.util.Map;
import org.springframework.http.HttpStatus;

/** 지정한 상태 코드로 {"error": message} 응답 (code 지정 시 "code" 필드 추가). ApiExceptionHandler 가 변환. */
public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String key;
    private final Map<String, String> args;

    public ApiException(HttpStatus status, String message) {
        this(status, message, null);
    }

    /** @param code 클라이언트가 분기에 쓰는 기계 판독용 사유 ({"error": ..., "code": ...} 로 응답) */
    public ApiException(HttpStatus status, String message, String code) {
        this(status, message, code, null, null);
    }

    private ApiException(HttpStatus status, String message, String code, String key, Map<String, String> args) {
        super(message);
        this.status = status;
        this.code = code;
        this.key = key;
        this.args = args;
    }

    /**
     * [1] 문구 키로 오류 생성: 메시지는 한국어 문구로 만들고, 응답할 때 요청 언어의 문구로 바꾼다.
     *
     * @param key i18n 문구 파일의 error.* 키
     * @param args 문구의 자리표시자 값 (없으면 생략)
     */
    public static ApiException of(HttpStatus status, String key) {
        return of(status, key, null, null);
    }

    public static ApiException of(HttpStatus status, String key, String code) {
        return of(status, key, code, null);
    }

    public static ApiException of(HttpStatus status, String key, String code, Map<String, String> args) {
        return new ApiException(status, ErrorTexts.ko(key, args), code, key, args);
    }

    /** 문구 키 (없으면 null) */
    public String key() {
        return key;
    }

    /** 문구 자리표시자 값 (없으면 null) */
    public Map<String, String> args() {
        return args;
    }

    public String code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }
}
