package dev.abandoned.aigame.security;

import java.io.IOException;

import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 인증 실패를 JSON 401 로 응답하는 진입점. 만료된 쿠키와 쿠키 없음을 메시지로 구분. */
public class JsonAuthEntryPoint implements AuthenticationEntryPoint {
    /**
     * [1] 인증 실패 401 응답
     *
     * SessionAuthFilter 가 만료 표시를 남겼으면 "Session expired...", 아니면 "Authentication required." 반환.
     */
    @Override
    public void commence(HttpServletRequest req, HttpServletResponse res, AuthenticationException e) throws IOException {
        boolean expired = req.getAttribute(SessionAuthFilter.EXPIRED_ATTR) != null;
        res.setStatus(401);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write(expired
                ? "{\"error\":\"Session expired. Please log in again.\"}"
                : "{\"error\":\"Authentication required.\"}");
    }
}
