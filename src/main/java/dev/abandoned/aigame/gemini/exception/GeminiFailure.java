package dev.abandoned.aigame.gemini.exception;

import org.springframework.http.HttpStatus;

/**
 * Gemini 호출 실패의 클라이언트 응답 명세: 자체 HTTP 상태, 분기용 고정 {@code code}, 플레이어용 메시지.
 * 업스트림 상세 메시지(길고 기술적)는 로그에만 남긴다.
 *
 * 401/403 은 절대 반환 금지: 클라이언트가 게임 경로의 401 을 로그인 만료로 보고 로그아웃 처리한다.
 */
public record GeminiFailure(HttpStatus status, String code, String message) {

    /** 문구 키 (error.<코드 소문자>): 응답할 때 요청 언어의 문구로 바꾼다 */
    public String key() {
        return "error." + code.toLowerCase();
    }

    private static final String TIMEOUT = "API Timeout"; // RetryingGeminiCallExecutor 의 타임아웃 예외 메시지와 일치해야 함

    /**
     * [1] 예외 체인에서 Gemini 실패 정보 추출
     *
     * 원인 체인을 따라 GeminiApiException 또는 타임아웃 메시지를 찾는다.
     *
     * @return 매핑된 GeminiFailure, Gemini 문제가 아니면 null
     */
    public static GeminiFailure of(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof GeminiApiException g) return fromStatus(g.status(), g.getMessage());
            if (TIMEOUT.equals(t.getMessage())) {
                return new GeminiFailure(HttpStatus.GATEWAY_TIMEOUT, "GEMINI_TIMEOUT",
                        "AI 응답이 제한 시간 안에 오지 않았습니다. 잠시 후 다시 시도해 주세요.");
            }
            if (t.getCause() == t) break;
        }
        return null;
    }

    /**
     * [1-1] 예외 체인에서 Gemini 실패 정보 추출 (이용자 키 문맥 구분)
     *
     * 이용자가 등록한 키로 나간 호출은 "서버의 키를 확인하라"는 문구가 맞지 않으므로 키 문제를 별도 코드로 매핑한다.
     * 키와 무관한 오류(혼잡, 타임아웃 등)는 기존 매핑을 그대로 쓴다.
     *
     * @param ownKey true 면 이용자 키로 나간 호출
     * @return 매핑된 GeminiFailure, Gemini 문제가 아니면 null
     */
    public static GeminiFailure of(Throwable e, boolean ownKey) {
        if (!ownKey) return of(e);
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof GeminiApiException g) return fromStatusOwnKey(g.status(), g.getMessage());
            if (t.getCause() == t) break;
        }
        return of(e);
    }

    /**
     * [2-1] 이용자 키 문맥의 업스트림 상태 코드별 실패 정보 매핑
     *
     * 401, 403, 키 오류 문구, 404(모델 접근 불가)는 400 계열로 바꾼다 (401, 403 은 클라이언트에 주지 않는다).
     */
    static GeminiFailure fromStatusOwnKey(int status, String upstreamMessage) {
        String detail = upstreamMessage == null ? "" : upstreamMessage.toLowerCase();
        if (status == 401 || status == 403 || detail.contains("api key not valid") || detail.contains("api_key_invalid")) {
            return new GeminiFailure(HttpStatus.BAD_REQUEST, "OWN_KEY_INVALID",
                    "등록한 API 키가 올바르지 않거나 이 서비스에서 쓸 수 없습니다. 키와 사용 권한(모델 접근, IP나 앱 제한)을 확인해 주세요. 제한 설정이 없는 예전 형식(AIza) 키는 구글이 거부할 수 있으니 AI Studio 에서 새로 발급한 키를 권장합니다.");
        }
        return switch (status) {
            case 402 -> new GeminiFailure(HttpStatus.PAYMENT_REQUIRED, "OWN_KEY_BILLING",
                    "등록한 API 키의 결제 설정에 문제가 있습니다. Google 계정의 결제 상태를 확인해 주세요.");
            case 429 -> new GeminiFailure(HttpStatus.TOO_MANY_REQUESTS, "OWN_KEY_RATE_LIMIT",
                    "등록한 API 키의 요청 한도를 초과했습니다. 잠시 후 다시 시도하거나 키의 사용 한도와 결제 설정을 확인해 주세요.");
            case 404 -> new GeminiFailure(HttpStatus.BAD_REQUEST, "OWN_KEY_MODEL",
                    "등록한 API 키로 서비스가 쓰는 모델에 접근할 수 없습니다. 모델 접근 권한을 확인해 주세요.");
            default -> fromStatus(status, upstreamMessage);
        };
    }

    /**
     * [2] 업스트림 상태 코드별 클라이언트 실패 정보 매핑
     *
     * 키 오류 문구가 포함되면 상태 코드와 무관하게 GEMINI_AUTH 로 처리한다.
     *
     * @param status 업스트림 HTTP 상태 코드
     * @param upstreamMessage 업스트림 오류 메시지 (null 허용)
     */
    static GeminiFailure fromStatus(int status, String upstreamMessage) {
        String detail = upstreamMessage == null ? "" : upstreamMessage.toLowerCase();
        // Gemini 는 잘못된 키를 401/403 이 아닌 400 INVALID_ARGUMENT 로 응답
        if (status == 401 || status == 403 || detail.contains("api key not valid") || detail.contains("api_key_invalid")) {
            return new GeminiFailure(HttpStatus.BAD_GATEWAY, "GEMINI_AUTH",
                    "AI 서비스 인증에 실패했습니다. 서버의 Gemini API 키와 권한을 확인해 주세요.");
        }
        return switch (status) {
            case 402 -> new GeminiFailure(HttpStatus.PAYMENT_REQUIRED, "GEMINI_BILLING",
                    "AI 서비스 결제 문제로 요청이 거절되었습니다. Google AI 계정의 결제 상태와 크레딧을 확인해 주세요.");
            case 429 -> new GeminiFailure(HttpStatus.TOO_MANY_REQUESTS, "GEMINI_RATE_LIMIT",
                    "AI 요청 한도를 초과했습니다. 잠시 후 다시 시도해 주세요. (계속되면 일일 사용량 한도일 수 있습니다.)");
            case 404 -> new GeminiFailure(HttpStatus.BAD_GATEWAY, "GEMINI_MODEL",
                    "AI 모델을 찾을 수 없습니다. 서버의 모델 이름 설정을 확인해 주세요.");
            case 500, 502, 503, 504 -> new GeminiFailure(HttpStatus.SERVICE_UNAVAILABLE, "GEMINI_UNAVAILABLE",
                    "AI 서버가 일시적으로 혼잡하거나 응답하지 않습니다. 잠시 후 다시 시도해 주세요.");
            default -> new GeminiFailure(HttpStatus.BAD_GATEWAY, "GEMINI_ERROR",
                    "AI 서비스 호출에 실패했습니다. 잠시 후 다시 시도해 주세요.");
        };
    }
}
