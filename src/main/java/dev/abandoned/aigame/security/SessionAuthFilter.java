package dev.abandoned.aigame.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** cp_token 쿠키를 읽어 서버 세션으로 인증 정보 설정. 유효하지 않은 쿠키는 보호 경로에서만 문제가 됨 (JsonAuthEntryPoint 참고). */
public class SessionAuthFilter extends OncePerRequestFilter {

    static final String EXPIRED_ATTR = "cp.session.expired";

    private final SessionService sessions;
    private final DisabledAccounts disabled;

    public SessionAuthFilter(SessionService sessions, DisabledAccounts disabled) {
        this.sessions = sessions;
        this.disabled = disabled;
    }

    /** 이벤트 스트림은 다른 디스패치에서 완료되므로 다시 인증해야 함 (생략하면 컨테이너가 접근 거부를 로그로 남김). */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    /**
     * [1] 쿠키 세션 인증
     *
     * 유효하면(비활성화된 계정의 세션은 무효) ROLE_ 권한으로 SecurityContext 설정, 무효면 요청에 만료 표시만 남기고 통과 (차단은 인가 규칙이 결정).
     * 첫 번째 cp_token 쿠키만 처리.
     */
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Cookie[] cookies = req.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (!SessionCookies.NAME.equals(c.getName()) || c.getValue().isEmpty()) continue;
                sessions.authenticate(c.getValue()).filter(user -> !disabled.contains(user.id())).ifPresentOrElse(user -> {
                    var auth = new UsernamePasswordAuthenticationToken(user, null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + user.role().toUpperCase())));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }, () -> req.setAttribute(EXPIRED_ATTR, true));
                break;
            }
        }
        chain.doFilter(req, res);
    }
}
