package dev.abandoned.aigame.userkey;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.gemini.exception.GeminiFailure;
import dev.abandoned.aigame.gemini.gateway.GeminiGateway;
import dev.abandoned.aigame.gemini.service.GeminiService;
import dev.abandoned.aigame.legal.service.TermsService;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 이용자 API 키의 등록, 조회, 삭제와 이용자 키 문맥 실행. 크레딧이 소진된 이용자가 등록한 키로 모델을 호출하기 위한 서비스.
 * 키는 {@link ApiKeyVault} 로 암호화해 저장하고 계정을 삭제하면 함께 삭제된다. 평문은 로그, 응답, 예외 메시지에 남기지 않는다.
 */
@Service
public class UserKeyService {
    private static final Logger log = LoggerFactory.getLogger(UserKeyService.class);
    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    public static final String REQUIRED_CODE = "OWN_KEY_REQUIRED";
    // 형식은 느슨하게만 거른다 (공백, 한글, 제어 문자 제외한 보이는 ASCII 20~300자). 구글이 키 형식을 바꿔 온 적이 있어(AIza... → AQ.... 점 포함)
    // 문자 집합을 좁게 잡으면 정상 키를 거절한다. 실제 유효성은 구글 호출로 검증한다.
    private static final Pattern KEY_FORMAT = Pattern.compile("[!-~]{20,300}");

    /** 화면에 내려가는 키 상태 (키 값 없음, 끝 4자리만). */
    public record Status(boolean enabled, boolean registered, String last4, Long updatedAt) {}

    private final AppProperties.UserKey cfg;
    private final ApiKeyVault vault;
    private final UserApiKeyRepository keys;
    private final GeminiGateway gateway;
    private final GameData data;
    private final TermsService terms;
    private final TransactionTemplate tx;

    public UserKeyService(AppProperties props, ApiKeyVault vault, UserApiKeyRepository keys, GeminiGateway gateway, GameData data,
                          TermsService terms, TransactionTemplate tx) {
        this.cfg = props.getUserKey();
        this.vault = vault;
        this.keys = keys;
        this.gateway = gateway;
        this.data = data;
        this.terms = terms;
        this.tx = tx;
    }

    /** [1] 기능 켜짐 여부 */
    public boolean enabled() {
        return cfg.isEnabled();
    }

    /** [2] 이용자가 키를 등록해 두었는지 (기능이 꺼져 있으면 항상 false) */
    public boolean has(long userId) {
        return enabled() && keys.existsById(userId);
    }

    /** [3] 키 상태 조회 (키 값 없음) */
    public Status status(long userId) {
        if (!enabled()) return new Status(false, false, null, null);
        return keys.findById(userId).map(k -> new Status(true, true, k.getLast4(), k.getUpdatedAt())).orElse(new Status(true, false, null, null));
    }

    /**
     * [4] 키 등록 (형식 검사, 구글 호출로 유효성 검증, 암호화 저장, 약관 동의 기록)
     *
     * 서사 모델과 임베딩 모델을 각각 가볍게 호출해 두 모델에 접근 가능한지 확인한 뒤에만 저장한다 (검증 호출 비용은 이용자 키에 청구).
     * 검증 호출은 트랜잭션 밖에서 수행한다.
     *
     * @param rawKey 이용자가 입력한 키 (앞뒤 공백 제거)
     * @param termsVersion 동의한 약관 버전 (현재 버전이어야 함)
     * @throws ApiException 기능 꺼짐 404, 약관 미동의 400, 형식이나 키 오류 400, 한도나 결제 문제 429, 402
     */
    public Status register(long userId, String rawKey, String termsVersion) {
        requireEnabled();
        terms.assertAccepted(termsVersion);
        String key = rawKey == null ? "" : rawKey.trim();
        if (!KEY_FORMAT.matcher(key).matches()) {
            throw ApiException.of(HttpStatus.BAD_REQUEST, "error.own_key_format", "OWN_KEY_INVALID");
        }
        verify(key);
        ApiKeyVault.Sealed sealed = vault.seal(userId, key);
        String last4 = key.substring(key.length() - 4);
        long now = System.currentTimeMillis();
        try {
            tx.executeWithoutResult(s -> save(userId, sealed, last4, now));
        } catch (DataIntegrityViolationException e) {
            tx.executeWithoutResult(s -> save(userId, sealed, last4, now));   // 동시에 첫 등록이 겹친 경우 한 번 더 (이번에는 갱신)
        }
        terms.record(userId, termsVersion);
        return new Status(true, true, last4, now);
    }

    /** [5] 키 삭제 (없어도 성공) */
    public void delete(long userId) {
        requireEnabled();
        tx.executeWithoutResult(s -> keys.deleteById(userId));
    }

    /**
     * [6] 경로에 맞는 키 문맥으로 작업 실행
     *
     * SERVER 면 그대로 실행. USER 면 저장된 키를 복호화해 호출 문맥에 묶는다. 키를 읽을 수 없으면 등록 요청 오류(402)를 던진다.
     * 모델 호출 실패가 밖으로 나오면 이용자 키 전용 오류 코드로 바꾼다 (서비스 키 오류 문구를 이용자에게 보이지 않기 위해).
     *
     * @throws ApiException 키를 읽을 수 없으면 402 OWN_KEY_REQUIRED, 이용자 키 호출 실패 시 매핑된 오류
     */
    public <T> T runAs(long userId, KeyRoute route, Supplier<T> body) {
        if (route != KeyRoute.USER) return body.get();
        String key = reveal(userId).orElseThrow(UserKeyService::required);
        try {
            return CallerKey.call(key, body);
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            GeminiFailure failure = GeminiFailure.of(e, true);
            if (failure != null) throw ApiException.of(failure.status(), failure.key(), failure.code());
            throw e;
        }
    }

    /** [7] 등록 요청 오류 (이용자 키 필요) */
    public static ApiException required() {
        return ApiException.of(HttpStatus.PAYMENT_REQUIRED, "error.own_key_required", REQUIRED_CODE);
    }

    /** [8] 저장된 키 복호화 (없거나 읽을 수 없으면 빈 값, 원인은 키 값 없이 경고만 남김) */
    private Optional<String> reveal(long userId) {
        try {
            return keys.findById(userId).map(k -> vault.open(userId, k.sealed()));
        } catch (IllegalStateException e) {
            log.warn("저장된 API 키를 읽지 못했습니다 (userId={}): {}", userId, e.getMessage());
            return Optional.empty();
        }
    }

    /** [9] 등록 전 유효성 검증: 임베딩 모델과 서사 모델을 각각 최소 호출 */
    private void verify(String key) {
        try {
            CallerKey.call(key, () -> {
                gateway.embed(GeminiService.EMBEDDING_MODEL, "ping");
                ArrayNode contents = F.arrayNode();
                contents.addObject().put("role", "user").putArray("parts").addObject().put("text", "ping");
                ObjectNode config = F.objectNode();
                config.put("maxOutputTokens", 16);
                gateway.generateContent(data.narrativeModel(), contents, config);
                return null;
            });
        } catch (RuntimeException e) {
            GeminiFailure failure = GeminiFailure.of(e, true);
            if (failure != null) throw ApiException.of(failure.status(), failure.key(), failure.code());
            log.warn("API 키 검증 중 예상하지 못한 오류: {}", e.getClass().getSimpleName());
            throw ApiException.of(HttpStatus.BAD_GATEWAY, "error.own_key_unverified", "OWN_KEY_UNVERIFIED");
        }
    }

    /** [10] 암호화 키가 준비되지 않았거나 기능이 꺼져 있으면 거절 */
    private void requireEnabled() {
        if (!enabled()) throw ApiException.of(HttpStatus.NOT_FOUND, "error.own_key_disabled");
        if (!vault.isReady()) throw ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "error.own_key_vault_unavailable");
    }

    /** [11] 같은 사용자의 행이 있으면 교체, 없으면 새로 저장 */
    private void save(long userId, ApiKeyVault.Sealed sealed, String last4, long now) {
        UserApiKey existing = keys.findById(userId).orElse(null);
        if (existing != null) existing.replace(sealed, last4, now);
        else keys.save(new UserApiKey(userId, sealed, last4, now));
    }
}
