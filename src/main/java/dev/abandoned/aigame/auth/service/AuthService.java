package dev.abandoned.aigame.auth.service;

import dev.abandoned.aigame.auth.dto.Credentials;
import dev.abandoned.aigame.auth.dto.RegisterRequest;
import dev.abandoned.aigame.auth.dto.UserResponse;
import dev.abandoned.aigame.auth.entity.EmailVerification;
import dev.abandoned.aigame.auth.entity.User;
import dev.abandoned.aigame.auth.mail.VerificationRequested;
import dev.abandoned.aigame.auth.repository.EmailVerificationRepository;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.legal.service.TermsService;
import dev.abandoned.aigame.profile.service.ProfileService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 계정 수명 주기 서비스. 쿠키 처리는 컨트롤러 몫이며 이 계층은 HTTP 를 모름. 인증 토큰은 SHA-256 해시로만 저장, 유효 24시간, 재발송 쿨다운 60초. */
@Service
public class AuthService {

    public static final String EMAIL_NOT_VERIFIED = "EMAIL_NOT_VERIFIED";
    public static final String ACCOUNT_DISABLED = "ACCOUNT_DISABLED";

    private static final String DEFAULT_ROLE = "player";
    private static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final EmailVerificationRepository verifications;
    private final ApplicationEventPublisher events;
    private final PasswordEncoder encoder;
    private final InviteService invites;
    private final ProfileService profiles;
    private final TermsService terms;
    /** 이메일이 없을 때도 비교를 수행해 로그인 응답 시간으로 가입 여부를 알 수 없게 하는 더미 해시. */
    private final String dummyHash;

    /** 더미 해시를 미리 계산해 둠. */
    public AuthService(UserRepository users, EmailVerificationRepository verifications,
                           ApplicationEventPublisher events, PasswordEncoder encoder, InviteService invites,
                           ProfileService profiles, TermsService terms) {
        this.profiles = profiles;
        this.terms = terms;
        this.users = users;
        this.verifications = verifications;
        this.events = events;
        this.encoder = encoder;
        this.invites = invites;
        this.dummyHash = encoder.encode("dummy-password-for-timing");
    }

    /**
     * [1] 초대 코드 확인 후 미인증 계정 생성 및 인증 링크 메일 발송 (트랜잭션 커밋 이후)
     *
     * 초대 코드는 이메일 중복 확인보다 먼저 점검해, 코드 없이는 가입 여부를 알아낼 수 없게 한다.
     * 약관 동의 확인, 초대 코드 점검, 이메일 중복 확인, 미인증 계정 저장 (role = player), 코드 소진, 프로필 생성과 약관 동의 기록, 인증 토큰 발급 순서.
     * 코드 소진이 실패하면 같은 트랜잭션의 계정 생성도 되돌려진다.
     *
     * @throws ApiException 403 (INVITE_INVALID) 코드를 쓸 수 없을 때, 409 중복 이메일 또는 동시 가입 경쟁에서 진 경우 발생
     */
    @Transactional
    public UserResponse register(RegisterRequest request) {
        terms.assertAccepted(request.termsVersion());
        invites.assertUsable(request.inviteCode(), request.email());
        if (users.findByEmail(request.email()).isPresent()) throw duplicate();
        try {
            User user = users.saveAndFlush(new User(request.email(), encoder.encode(request.password()), DEFAULT_ROLE));
            invites.consume(request.inviteCode(), request.email(), user.getId());
            profiles.createFor(user.getId());
            terms.record(user.getId(), request.termsVersion());
            issueVerification(user);
            return UserResponse.of(user, false, profiles.display(user.getId()));
        } catch (DataIntegrityViolationException e) {
            throw duplicate(); // 동시 가입 경쟁에서 짐 (유니크 제약 위반)
        }
    }

    /**
     * [2] 로그인 인증
     *
     * 이메일이 없어도 더미 해시와 비교해 응답 시간을 맞춤. 이메일 없음과 비밀번호 불일치는 같은 401 메시지.
     *
     * @throws ApiException 401 인증 실패, 403 (ACCOUNT_DISABLED) 비활성화된 계정, 403 (EMAIL_NOT_VERIFIED) 이메일 미인증 시 발생
     */
    @Transactional(readOnly = true)
    public UserResponse login(Credentials credentials) {
        Optional<User> user = users.findByEmail(credentials.email());
        boolean ok = encoder.matches(credentials.password(), user.map(User::getPasswordHash).orElse(dummyHash));
        if (user.isEmpty() || !ok) {
            throw ApiException.of(HttpStatus.UNAUTHORIZED, "error.login_failed");
        }
        if (user.get().isDisabled()) {
            throw ApiException.of(HttpStatus.FORBIDDEN, "error.account_disabled", ACCOUNT_DISABLED);
        }
        if (!user.get().isEmailVerified()) {
            throw ApiException.of(HttpStatus.FORBIDDEN, "error.email_not_verified", EMAIL_NOT_VERIFIED);
        }
        return UserResponse.of(user.get(), !invites.hasAccess(user.get().getId()), profiles.display(user.get().getId()));
    }

    /**
     * [3] 메일 토큰으로 이메일 인증 처리
     *
     * 토큰 해시로 조회. 만료됐으면 항목 삭제 후 false. 성공 시 계정을 인증 상태로 바꾸고 해당 사용자의 토큰 전체 삭제.
     *
     * @return 없는 토큰, 사용된 토큰, 만료 토큰이면 false
     */
    @Transactional
    public boolean verifyEmail(String token) {
        if (token == null || token.isBlank()) return false;
        Optional<EmailVerification> found = verifications.findById(hash(token));
        if (found.isEmpty()) return false;
        EmailVerification verification = found.get();
        if (verification.getExpiresAt() < System.currentTimeMillis()) {
            verifications.delete(verification);
            return false;
        }
        users.findById(verification.getUserId()).ifPresent(User::markEmailVerified);
        verifications.deleteByUserId(verification.getUserId());
        return true;
    }

    /**
     * [4] 미인증 계정에 새 인증 링크 재발송
     *
     * 없는 이메일, 이미 인증된 이메일은 대상 아님 (가입 여부 노출 방지). 직전 발송 후 RESEND_COOLDOWN 이내면 발송하지 않음. 어느 경우에도 예외 없이 종료.
     */
    @Transactional
    public void resendVerification(String email) {
        users.findByEmail(email).filter(u -> !u.isEmailVerified()).ifPresent(user -> {
            boolean cooling = verifications.findFirstByUserIdOrderByCreatedAtDesc(user.getId())
                    .map(v -> System.currentTimeMillis() - v.getCreatedAt() < RESEND_COOLDOWN.toMillis())
                    .orElse(false);
            if (!cooling) issueVerification(user);
        });
    }

    /**
     * [5] 현재 사용자 조회
     *
     * @throws ApiException 401 계정이 더 이상 없을 때 발생
     */
    @Transactional(readOnly = true)
    public UserResponse currentUser(long userId) {
        return users.findById(userId).map(u -> UserResponse.of(u, !invites.hasAccess(u.getId()), profiles.display(u.getId())))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Account no longer exists."));
    }

    /** [6] 계정 영구 삭제 (저장 슬롯과 벡터 기억도 FK 연쇄 삭제). 즉시 flush 해 FK 연쇄 삭제를 같은 트랜잭션에서 확정 */
    @Transactional
    public void deleteAccount(long userId) {
        users.deleteById(userId);
        users.flush();
    }

    /**
     * [7] 인증 토큰 발급
     *
     * 32바이트 난수를 URL-safe Base64 로 인코딩. 기존 토큰은 삭제하고 해시만 저장.
     * 메일 발송 이벤트는 커밋 이후 처리되도록 발행.
     */
    private void issueVerification(User user) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long now = System.currentTimeMillis();
        verifications.deleteByUserId(user.getId());
        verifications.save(new EmailVerification(hash(token), user.getId(), now + TOKEN_TTL.toMillis(), now));
        events.publishEvent(new VerificationRequested(user.getEmail(), token));
    }

    /** [8] 토큰의 SHA-256 hex 해시 계산 */
    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 은 모든 JVM 필수 알고리즘
        }
    }

    /** [9] 이메일 중복 409 예외 생성 */
    private static ApiException duplicate() {
        return ApiException.of(HttpStatus.CONFLICT, "error.email_taken");
    }
}
