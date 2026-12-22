package dev.abandoned.aigame.security;

import dev.abandoned.aigame.config.AppProperties;
import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** 로그인 세션 쿠키(cp_token) 속성: httpOnly, SameSite=Lax, 경로 /, secure 는 app.secure-cookie 설정을 따른다. */
@Component
public class SessionCookies {

    public static final String NAME = "cp_token";

    private final AppProperties props;

    public SessionCookies(AppProperties props) {
        this.props = props;
    }

    /** [1] 로그인용 Set-Cookie 헤더 값 (수명 = 세션 절대 만료) */
    public String loginCookie(SessionService.Issued issued) {
        return base(issued.token()).maxAge(Duration.ofSeconds(issued.maxAgeSeconds())).build().toString();
    }

    /** [2] 세션 삭제용 Set-Cookie 헤더 값 (빈 값, maxAge 0) */
    public String clearCookie() {
        return base("").maxAge(0).build().toString();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(props.isSecureCookie()).sameSite("Lax").path("/");
    }
}
