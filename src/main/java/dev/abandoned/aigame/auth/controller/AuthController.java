package dev.abandoned.aigame.auth.controller;

import dev.abandoned.aigame.auth.dto.Credentials;
import dev.abandoned.aigame.auth.dto.RegisterRequest;
import dev.abandoned.aigame.auth.dto.EmailRequest;
import dev.abandoned.aigame.auth.dto.RegistrationResponse;
import dev.abandoned.aigame.auth.dto.UserResponse;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.auth.service.AuthService;
import dev.abandoned.aigame.security.AuthUser;
import dev.abandoned.aigame.security.SessionCookies;
import dev.abandoned.aigame.security.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 인증 API (/api/auth). 가입, 이메일 인증, 로그인, 로그아웃, 내 정보, 계정 삭제. 쿠키 처리는 이 계층에서 담당. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService auth;
    private final SessionService sessions;
    private final SessionCookies cookies;
    private final String publicUrl;

    /** 공개 주소 끝의 슬래시는 제거해 저장 (리다이렉트 URL 이중 슬래시 방지). */
    public AuthController(AuthService auth, SessionService sessions, SessionCookies cookies, AppProperties props) {
        this.auth = auth;
        this.sessions = sessions;
        this.cookies = cookies;
        this.publicUrl = props.getPublicUrl().replaceAll("/+$", "");
    }

    /**
     * [1] POST /api/auth/register - 가입
     *
     * 세션 쿠키는 발급하지 않음 (메일 링크로 인증 필요).
     *
     * @return 201 {user, verificationRequired}
     */
    @PostMapping("/register")
    ResponseEntity<RegistrationResponse> register(@Valid @RequestBody RegisterRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(RegistrationResponse.of(auth.register(body)));
    }

    /**
     * [2] GET /api/auth/verify-email - 메일 링크 인증
     *
     * 인증 처리 후 앱 주소로 302 이동 (성공 ?verified=1, 실패 ?verified=0).
     *
     * @param token 메일로 보낸 인증 토큰
     */
    @GetMapping("/verify-email")
    ResponseEntity<Void> verifyEmail(@RequestParam(name = "token", required = false) String token) {
        String result = auth.verifyEmail(token) ? "1" : "0";
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(publicUrl + "/?verified=" + result)).build();
    }

    /**
     * [3] POST /api/auth/resend-verification - 인증 메일 재발송
     *
     * 등록 여부와 무관하게 항상 {"ok": true} 반환 (가입된 이메일 노출 방지).
     */
    @PostMapping("/resend-verification")
    ResponseEntity<Map<String, Boolean>> resendVerification(@Valid @RequestBody EmailRequest body) {
        auth.resendVerification(body.email());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * [4] POST /api/auth/login - 로그인
     *
     * @return 사용자 정보와 세션 쿠키 (Set-Cookie)
     */
    @PostMapping("/login")
    ResponseEntity<UserResponse> login(@Valid @RequestBody Credentials body, HttpServletRequest request) {
        UserResponse res = auth.login(body);
        var issued = sessions.issue(res.user().id(), request.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.loginCookie(issued))
                .body(res);
    }

    /** [5] POST /api/auth/logout - 로그아웃 (서버 세션 삭제 + 세션 쿠키 삭제) */
    @PostMapping("/logout")
    ResponseEntity<Map<String, Boolean>> logout(@CookieValue(name = SessionCookies.NAME, required = false) String token) {
        sessions.revoke(token);
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.clearCookie()).body(Map.of("ok", true));
    }

    /** [5-1] POST /api/auth/logout-all - 모든 기기 로그아웃 (이 기기 포함, 로그인 필요) */
    @PostMapping("/logout-all")
    ResponseEntity<Map<String, Object>> logoutAll(@AuthenticationPrincipal AuthUser user) {
        int removed = sessions.revokeAll(user.id());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.clearCookie()).body(Map.of("ok", true, "revoked", removed));
    }

    /**
     * [6] GET /api/auth/me - 현재 로그인 사용자 조회
     *
     * @return 사용자 정보
     */
    @GetMapping("/me")
    UserResponse me(@AuthenticationPrincipal AuthUser user) {
        return auth.currentUser(user.id());
    }

    /** [7] DELETE /api/auth/me - 계정 삭제 후 세션 쿠키 삭제 */
    @DeleteMapping("/me")
    ResponseEntity<Map<String, Boolean>> deleteMe(@AuthenticationPrincipal AuthUser user) {
        auth.deleteAccount(user.id());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.clearCookie()).body(Map.of("ok", true));
    }
}
