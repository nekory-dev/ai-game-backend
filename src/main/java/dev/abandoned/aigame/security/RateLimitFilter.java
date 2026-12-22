package dev.abandoned.aigame.security;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 경로 접두사 하나에 대한 IP별 고정 윈도 요청 제한 (모든 요청을 집계, express-rate-limit 기본 동작과 동일).
 * 원격 주소는 server.forward-headers-strategy=native 설정으로 신뢰 프록시의 X-Forwarded-For 를 따름.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    /** IP별 토큰 버킷과 생성 시각 */
    private record Entry(Bucket bucket, long createdNanos) {}

    private final String prefix;
    private final int limit;
    private final Duration window;
    private final String message;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final java.util.function.Predicate<String> exempt;

    public RateLimitFilter(String prefix, int limit, Duration window, String message) {
        this(prefix, limit, window, message, p -> false);
    }

    /** {@code exempt}: 집계에서 제외할 경로 (이벤트 스트림과 입력 중 초안 저장이 게임 호출 한도를 소모하면 안 됨). */
    public RateLimitFilter(String prefix, int limit, Duration window, String message, java.util.function.Predicate<String> exempt) {
        this.prefix = prefix;
        this.limit = limit;
        this.window = window;
        this.message = message;
        this.exempt = exempt;
    }

    /** [1] 제한 대상 판정: 접두사 밖의 경로, OPTIONS 요청, 제외 경로는 필터를 건너뜀 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String path = req.getRequestURI();
        return !(path.equals(prefix) || path.startsWith(prefix + "/")) || "OPTIONS".equals(req.getMethod()) || exempt.test(path);
    }

    /**
     * [2] IP별 요청 횟수 제한
     *
     * 한도 초과 시 429 와 Retry-After (최소 1초) 반환.
     */
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        evictExpired();
        Entry entry = entries.computeIfAbsent(req.getRemoteAddr(), k -> new Entry(
                Bucket.builder()
                        .addLimit(Bandwidth.builder().capacity(limit).refillIntervally(limit, window).build())
                        .build(),
                System.nanoTime()));
        ConsumptionProbe probe = entry.bucket().tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            chain.doFilter(req, res);
            return;
        }
        res.setStatus(429);
        res.setHeader("Retry-After", Long.toString(Math.max(1, Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds())));
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write("{\"error\":\"" + message + "\"}");
    }

    /** [3] 항목이 10000개 이상이면 윈도 시간이 지난 IP 항목 제거 (메모리 누수 방지) */
    private void evictExpired() {
        if (entries.size() < 10_000) return;
        long now = System.nanoTime();
        entries.values().removeIf(e -> now - e.createdNanos() > window.toNanos());
    }
}
