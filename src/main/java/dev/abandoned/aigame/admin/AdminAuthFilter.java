package dev.abandoned.aigame.admin;

import dev.abandoned.aigame.auth.entity.User;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * /api/admin/** 의 관문. 관리자 API 가 꺼져 있거나 요청 Host 가 관리자 호스트가 아니면 존재하지 않는 경로처럼 404,
 * 로그인과 로그아웃을 제외한 모든 요청은 유효한 cp_admin 쿠키와 "지금도 활성인 관리자 계정"을 요구한다.
 * 일반 사용자 쿠키(cp_token)는 이 경로에서 인증 수단이 아니다.
 * 서블릿 필터로 자동 등록되지 않도록 빈이 아니라 보안 필터 체인에서만 생성한다 (다른 보안 필터와 같은 방식).
 */
public class AdminAuthFilter extends OncePerRequestFilter {

    private static final String ATTR = "cp.admin.user";
    private static final String LOGIN = "/api/admin/auth/login";
    private static final String LOGOUT = "/api/admin/auth/logout";

    private final AdminJwt jwt;
    private final AppProperties props;
    private final UserRepository users;

    public AdminAuthFilter(AdminJwt jwt, AppProperties props, UserRepository users) {
        this.jwt = jwt;
        this.props = props;
        this.users = users;
    }

    /** [1] 인증된 관리자의 사용자 id 조회 (필터를 통과한 요청에서만 호출) */
    public static long adminOf(HttpServletRequest req) {
        return (Long) req.getAttribute(ATTR);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String path = req.getRequestURI();
        return !(path.equals("/api/admin") || path.startsWith("/api/admin/"));
    }

    /**
     * [2] 관리자 경로 접근 검사
     *
     * 순서: 기능 켜짐과 호스트 일치(404) -> 로그인과 로그아웃은 통과 -> 쿠키 검증과 계정 상태 확인(401).
     */
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        if (!jwt.enabled() || !hostMatches(req)) {
            write(res, 404, "Not found.");
            return;
        }
        String path = req.getRequestURI();
        if (!path.equals(LOGIN) && !path.equals(LOGOUT)) {
            Long id = adminIdFromCookie(req);
            if (id == null || !stillAnActiveAdmin(id)) {
                write(res, 401, "Authentication required.");
                return;
            }
            req.setAttribute(ATTR, id);
        }
        chain.doFilter(req, res);
    }

    /** [3] Host 헤더(포트 제외)가 설정된 관리자 호스트와 같은지 (대소문자 무시) */
    private boolean hostMatches(HttpServletRequest req) {
        String host = req.getHeader("Host");
        if (host == null) return false;
        return host.replaceFirst(":\\d+$", "").equalsIgnoreCase(props.getAdmin().getHost());
    }

    /** [4] 첫 cp_admin 쿠키에서 사용자 id 추출 */
    private Long adminIdFromCookie(HttpServletRequest req) {
        Cookie[] cookies = req.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) {
            if (AdminJwt.COOKIE.equals(c.getName()) && !c.getValue().isEmpty()) return jwt.verify(c.getValue()).orElse(null);
        }
        return null;
    }

    /** [5] 세션이 유효해도 계정이 지금 관리자이고 활성이고 인증된 상태인지 DB 로 재확인 */
    private boolean stillAnActiveAdmin(long id) {
        return users.findById(id).filter(User::isEmailVerified).filter(u -> !u.isDisabled())
                .filter(u -> "admin".equalsIgnoreCase(u.getRole())).isPresent();
    }

    private static void write(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
