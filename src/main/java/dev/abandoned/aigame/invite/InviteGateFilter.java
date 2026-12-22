package dev.abandoned.aigame.invite;

import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.security.AuthUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 초대 코드를 입력하지 않은 일반 계정의 서비스 사용을 막는 관문 (게임, AI, 저장, 기억, 크레딧와 결제 API). 설정이 꺼져 있으면 아무것도 하지 않는다.
 * 로그인되지 않은 요청은 그대로 통과시켜 기존 인증 규칙이 401 로 응답하게 하고, 인증 관련 경로(/api/auth/**)는 대상이 아니라서
 * 코드 입력 화면에 필요한 내 정보 조회, 코드 입력, 코드 요청, 로그아웃은 막히지 않는다.
 */
public class InviteGateFilter extends OncePerRequestFilter {

    public static final String CODE = "INVITE_REQUIRED";
    private static final List<String> PROTECTED = List.of("/api/game", "/api/gemini", "/api/saves", "/api/vectors", "/api/credits", "/api/payments");

    private final InviteService invites;

    public InviteGateFilter(InviteService invites) {
        this.invites = invites;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String path = req.getRequestURI();
        return PROTECTED.stream().noneMatch(p -> path.equals(p) || path.startsWith(p + "/"));
    }

    /**
     * [1] 자격 없는 로그인 계정 거절
     *
     * @throws IOException 응답 쓰기 실패 시
     */
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (invites.required() && auth != null && auth.getPrincipal() instanceof AuthUser user && !invites.hasAccess(user.id())) {
            res.setStatus(403);
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            res.setCharacterEncoding("UTF-8");
            res.getWriter().write("{\"error\":\"초대 코드가 필요합니다. 초대 코드를 입력해 주세요.\",\"code\":\"" + CODE + "\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
