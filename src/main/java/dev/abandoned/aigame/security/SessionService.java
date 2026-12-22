package dev.abandoned.aigame.security;

import dev.abandoned.aigame.auth.entity.UserSession;
import dev.abandoned.aigame.auth.repository.SessionLookup;
import dev.abandoned.aigame.auth.repository.UserSessionRepository;
import dev.abandoned.aigame.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 서버 저장 로그인 세션. 쿠키에는 무작위 토큰(32바이트, URL-safe Base64)만 두고 DB 에는 SHA-256 해시만 저장한다.
 * 만료는 절대 만료(app.session.absolute-days)와 유휴 만료(app.session.idle-days) 두 가지이고, 사용자당 세션 수는 app.session.max-per-user 로 제한한다.
 * role 과 비활성 여부는 요청마다 users 에서 읽으므로 권한 변경, 정지가 즉시 반영된다.
 */
@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long DAY_MS = Duration.ofDays(1).toMillis();
    /** 마지막 사용 시각을 쓰는 최소 간격 (요청마다 쓰기 방지) */
    private static final long TOUCH_INTERVAL_MS = Duration.ofMinutes(5).toMillis();
    private static final int USER_AGENT_MAX = 200;

    /** 발급 결과: 쿠키에 담을 토큰 원문과 쿠키 수명(초) */
    public record Issued(String token, long maxAgeSeconds) {}

    private final UserSessionRepository sessions;
    private final AppProperties.Session policy;

    public SessionService(UserSessionRepository sessions, AppProperties props) {
        this.sessions = sessions;
        this.policy = props.getSession();
    }

    /**
     * [1] 세션 발급 (로그인마다 새 토큰)
     *
     * 사용자당 상한을 넘으면 가장 오래된 세션부터 삭제한다.
     */
    @Transactional
    public Issued issue(long userId, String userAgent) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long now = System.currentTimeMillis();
        long expiresAt = now + policy.getAbsoluteDays() * DAY_MS;
        String agent = userAgent == null ? null : userAgent.length() > USER_AGENT_MAX ? userAgent.substring(0, USER_AGENT_MAX) : userAgent;
        String hash = hash(token);
        sessions.saveAndFlush(new UserSession(hash, userId, now, expiresAt, agent));
        List<String> mine = sessions.hashesOldestFirst(userId);
        int excess = mine.size() - policy.getMaxPerUser();
        for (int i = 0, removed = 0; i < mine.size() && removed < excess; i++) {
            if (mine.get(i).equals(hash)) continue;
            sessions.deleteOne(mine.get(i));
            removed++;
        }
        return new Issued(token, Duration.ofDays(policy.getAbsoluteDays()).toSeconds());
    }

    /**
     * [2] 쿠키 토큰으로 인증
     *
     * 없는 토큰, 절대 만료, 유휴 만료, 비활성 계정은 빈 Optional (만료된 행은 지운다). 유효하면 마지막 사용 시각을 5분 간격으로 갱신한다.
     *
     * @return role 은 지금의 users 값
     */
    @Transactional
    public Optional<AuthUser> authenticate(String token) {
        if (token == null || token.isEmpty()) return Optional.empty();
        String hash = hash(token);
        Optional<SessionLookup> found = sessions.lookup(hash);
        if (found.isEmpty()) return Optional.empty();
        SessionLookup s = found.get();
        long now = System.currentTimeMillis();
        if (s.expiresAt() <= now || s.lastSeenAt() + policy.getIdleDays() * DAY_MS <= now) {
            sessions.deleteOne(hash);
            return Optional.empty();
        }
        if (s.disabled()) return Optional.empty();
        if (now - s.lastSeenAt() >= TOUCH_INTERVAL_MS) sessions.touch(hash, now);
        return Optional.of(new AuthUser(s.userId(), s.role() == null ? "player" : s.role()));
    }

    /** [3] 현재 세션 삭제 (로그아웃) */
    @Transactional
    public void revoke(String token) {
        if (token == null || token.isEmpty()) return;
        sessions.deleteOne(hash(token));
    }

    /**
     * [4] 사용자의 모든 세션 삭제 (모든 기기 로그아웃, 계정 정지)
     *
     * @return 삭제한 세션 수
     */
    @Transactional
    public int revokeAll(long userId) {
        return sessions.deleteAllOf(userId);
    }

    /**
     * [5] 지정한 세션을 뺀 사용자의 세션 삭제 (비밀번호 변경 기능이 생기면 호출)
     *
     * @return 삭제한 세션 수
     */
    @Transactional
    public int revokeAllExcept(long userId, String keepToken) {
        return keepToken == null ? sessions.deleteAllOf(userId) : sessions.deleteAllExcept(userId, hash(keepToken));
    }

    /** [6] 절대 만료가 지난 세션 정리 (매시간) */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 300_000)
    @Transactional
    public void purgeExpired() {
        int removed = sessions.deleteExpired(System.currentTimeMillis());
        if (removed > 0) log.info("만료된 로그인 세션 {}건 정리", removed);
    }

    /** [7] 토큰의 SHA-256 hex 해시 */
    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // SHA-256 은 모든 JVM 필수 알고리즘
        }
    }
}
