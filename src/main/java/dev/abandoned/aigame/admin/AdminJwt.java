package dev.abandoned.aigame.admin;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import dev.abandoned.aigame.config.AppProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 관리자 세션 토큰. 일반 사용자 JWT 와 다른 비밀(app.admin.jwt-secret)과 다른 audience 로 서명하고, 쿠키 이름(cp_admin)과
 * 경로(/api/admin)도 달라서 두 세션이 서로 통용되지 않는다. 비밀이나 호스트가 비어 있으면 비활성.
 */
@Component
public class AdminJwt {

    public static final String COOKIE = "cp_admin";
    private static final String AUDIENCE = "aigame-admin";
    private static final String PATH = "/api/admin";

    private final AppProperties props;
    private final Algorithm algorithm;
    private final JWTVerifier verifier;

    public AdminJwt(AppProperties props) {
        this.props = props;
        String secret = props.getAdmin().getJwtSecret();
        this.algorithm = secret.isBlank() ? null : Algorithm.HMAC256(secret);
        this.verifier = algorithm == null ? null : JWT.require(algorithm).withAudience(AUDIENCE).build();
    }

    /** [1] 관리자 API 사용 가능 여부 (호스트와 비밀이 모두 설정됨) */
    public boolean enabled() {
        return algorithm != null && !props.getAdmin().getHost().isBlank();
    }

    /** [2] 관리자 세션 쿠키 생성 (httpOnly, SameSite=Strict, 경로 /api/admin, 수명은 설정 분) */
    public String loginCookie(long userId) {
        Duration ttl = Duration.ofMinutes(props.getAdmin().getSessionMinutes());
        String token = JWT.create().withSubject(Long.toString(userId)).withAudience(AUDIENCE)
                .withIssuedAt(Instant.now()).withExpiresAt(Instant.now().plus(ttl)).sign(algorithm);
        return base(token).maxAge(ttl).build().toString();
    }

    /** [3] 관리자 세션 삭제용 쿠키 생성 */
    public String clearCookie() {
        return base("").maxAge(0).build().toString();
    }

    /**
     * [4] 관리자 세션 토큰 검증
     *
     * @return 유효하면 사용자 id, 서명 불일치, audience 불일치, 만료 등은 빈 Optional
     */
    public Optional<Long> verify(String token) {
        if (verifier == null) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(verifier.verify(token).getSubject()));
        } catch (JWTVerificationException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(props.isSecureCookie()).sameSite("Strict").path(PATH);
    }
}
