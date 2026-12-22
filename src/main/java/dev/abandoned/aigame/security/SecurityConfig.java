package dev.abandoned.aigame.security;

import java.time.Duration;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import dev.abandoned.aigame.common.BodySizeLimitFilter;
import dev.abandoned.aigame.config.AppProperties;

/**
 * 쿠키 JWT 기반 무상태 보안 설정.
 *
 * CSRF 보호는 의도적으로 비활성화. 세션 쿠키가 SameSite=Lax 라 교차 사이트 POST/PUT/DELETE 에 실리지 않고,
 * 상태 변경 엔드포인트는 application/json 본문만 받으므로 교차 사이트 HTML 폼은 CORS 사전 요청
 * (CORS_ORIGINS 로 제한) 없이 보낼 수 없음.
 */
@Configuration
public class SecurityConfig {

    /** [1] 비밀번호 해시기 등록 (BCrypt, cost 12) */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * [2] 보안 필터 체인 구성
     *
     * 무상태 세션, 기본 인증/폼 로그인/로그아웃 비활성, 보안 헤더 적용, 인증 실패는 JSON 401.
     * 필터 순서: 본문 크기 제한, 요청 제한 (auth, gemini, game, 사용자 API 키, admin 로그인), 세션 인증, 관리자 인증 (/api/admin/** 만). 모두 BasicAuthenticationFilter 앞에 배치.
     * 인증 필요 경로: /api/auth/me, /api/auth/logout-all, /api/auth/profile, /api/auth/redeem-invite, /api/auth/invite-request, /api/saves, /api/vectors, /api/gemini, /api/game, /api/credits, /api/payments.
     * 초대 코드가 필수인 설정에서는 코드를 입력하지 않은 일반 계정이 /api/saves, /api/vectors, /api/gemini, /api/game, /api/credits, /api/payments 를 쓰지 못한다 (InviteGateFilter).
     */
    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, SessionService sessions, AppProperties props, DisabledAccounts disabled,
                                   dev.abandoned.aigame.admin.AdminJwt adminJwt, dev.abandoned.aigame.auth.repository.UserRepository users,
                                   dev.abandoned.aigame.invite.service.InviteService invites) throws Exception {
        var entryPoint = new JsonAuthEntryPoint();
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(Customizer.withDefaults())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .requestCache(c -> c.disable())
            .headers(h -> h
                .frameOptions(f -> f.deny())
                .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .crossOriginOpenerPolicy(c -> c.policy(
                    org.springframework.security.web.header.writers.CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy.SAME_ORIGIN))
                .crossOriginResourcePolicy(c -> c.policy(
                    org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy.SAME_ORIGIN)))
            .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint)
                .accessDeniedHandler((req, res, ex) -> entryPoint.commence(req, res, null)))
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.GET, "/api/auth/me").authenticated()
                .requestMatchers(HttpMethod.DELETE, "/api/auth/me").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/auth/logout-all").authenticated()
                .requestMatchers("/api/auth/profile", "/api/auth/profile/**").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/auth/redeem-invite", "/api/auth/invite-request").authenticated()
                .requestMatchers("/api/saves/**", "/api/saves", "/api/vectors/**", "/api/vectors", "/api/gemini/**", "/api/game/**",
                    "/api/credits/**", "/api/credits", "/api/payments/**", "/api/payments").authenticated()
                // 그 외 (health, auth, 없는 /api 경로는 404 JSON) 는 모두 허용
                .anyRequest().permitAll())
            .addFilterBefore(new BodySizeLimitFilter(), BasicAuthenticationFilter.class)
            .addFilterBefore(new RateLimitFilter("/api/auth", props.getRateLimit().getAuthPer15Min(),
                Duration.ofMinutes(15), "Too many attempts. Try again later."), BasicAuthenticationFilter.class)
            .addFilterBefore(new RateLimitFilter("/api/gemini", props.getRateLimit().getAiPerMin(),
                Duration.ofMinutes(1), "Too many requests. Slow down."), BasicAuthenticationFilter.class)
            .addFilterBefore(new RateLimitFilter("/api/game", props.getRateLimit().getAiPerMin(),
                Duration.ofMinutes(1), "Too many requests. Slow down.", p -> p.equals("/api/game/events") || p.matches("/api/game/sessions/[^/]+/draft")), BasicAuthenticationFilter.class)
            .addFilterBefore(new RateLimitFilter("/api/payments", props.getRateLimit().getAiPerMin(),
                Duration.ofMinutes(1), "Too many requests. Slow down."), BasicAuthenticationFilter.class)
            .addFilterBefore(new RateLimitFilter("/api/credits/api-key", props.getRateLimit().getUserKeyPerMin(),
                Duration.ofMinutes(1), "Too many requests. Slow down."), BasicAuthenticationFilter.class)
            .addFilterBefore(new RateLimitFilter("/api/admin/auth", props.getRateLimit().getAuthPer15Min(),
                Duration.ofMinutes(15), "Too many attempts. Try again later."), BasicAuthenticationFilter.class)
            .addFilterBefore(new SessionAuthFilter(sessions, disabled), BasicAuthenticationFilter.class)
            .addFilterAfter(new dev.abandoned.aigame.invite.InviteGateFilter(invites), SessionAuthFilter.class)
            .addFilterBefore(new dev.abandoned.aigame.admin.AdminAuthFilter(adminJwt, props, users), BasicAuthenticationFilter.class);
        return http.build();
    }

    /**
     * [3] CORS 정책 등록
     *
     * app.cors-origins 만 허용, 쿠키 전송을 위해 자격 증명 허용.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(AppProperties props) {
        var cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(props.getCorsOrigins());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setAllowCredentials(true);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
