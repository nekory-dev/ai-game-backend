package dev.abandoned.aigame.invite.service;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.invite.entity.InviteCode;
import dev.abandoned.aigame.invite.entity.InviteUse;
import dev.abandoned.aigame.invite.entity.SignupRequest;
import dev.abandoned.aigame.invite.mail.InviteMailer;
import dev.abandoned.aigame.invite.repository.InviteCodeRepository;
import dev.abandoned.aigame.invite.repository.InviteUseRepository;
import dev.abandoned.aigame.invite.repository.SignupRequestRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Locale;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 초대 코드와 가입 신청 서비스. 코드 원문은 발급 응답과 메일에만 존재하고 DB 에는 해시만 저장된다.
 * 코드는 헷갈리는 글자(0 O 1 I L)를 뺀 31자에서 16자를 무작위로 뽑고(약 79비트),
 * 4자씩 하이픈으로 나누어 보여준다. 입력은 대소문자, 하이픈, 공백을 무시한다. 오류 응답은 이유를 구분하지 않는다.
 */
@Service
public class InviteService {

    /** 발급된 코드: 원문은 이 객체에만 있으며 이후 다시 조회할 수 없다. */
    public record Issued(long id, String code, Long expiresAt) {}

    /** 코드가 올바르지 않거나 사용할 수 없을 때의 기계 판독용 사유 */
    public static final String INVITE_INVALID = "INVITE_INVALID";

    private static final Logger log = LoggerFactory.getLogger(InviteService.class);
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 16;
    private static final int NOTE_MAX = 200;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final InviteCodeRepository codes;
    private final InviteUseRepository uses;
    private final SignupRequestRepository requests;
    private final UserRepository users;
    private final InviteMailer mailer;
    private final AppProperties.Invite invite;
    /** 코드를 입력한 계정 id 의 메모리 집합 (요청마다 DB 를 조회하지 않기 위함, 인스턴스가 하나라는 전제). 시작할 때 invite_use 에서 적재. */
    private final Set<Long> redeemed = ConcurrentHashMap.newKeySet();

    public InviteService(InviteCodeRepository codes, InviteUseRepository uses, SignupRequestRepository requests, UserRepository users,
                         InviteMailer mailer, AppProperties props) {
        this.codes = codes;
        this.uses = uses;
        this.requests = requests;
        this.users = users;
        this.mailer = mailer;
        this.invite = props.getInvite();
    }

    /** [0] 시작 시 코드를 입력한 계정 적재 */
    @PostConstruct
    void load() {
        uses.findAll().forEach(u -> redeemed.add(u.getUserId()));
    }

    /** [1] 초대 코드를 입력해야 서비스를 쓸 수 있는 설정인지 (관리자는 제외) */
    public boolean required() {
        return invite.isRequired();
    }

    /**
     * [1-1] 이 계정이 서비스(게임, AI, 저장, 기억)를 쓸 수 있는지
     *
     * 설정이 꺼져 있으면 모두 허용. 켜져 있으면 코드를 입력한 계정과 관리자(DB 의 현재 역할 기준)만 허용한다.
     *
     * 입력한 계정은 메모리 집합으로 바로 통과. 아니면 DB 의 현재 역할이 관리자인지로 판정한다 (토큰의 역할 값은 승격, 강등 뒤에도 남으므로 믿지 않음).
     */
    public boolean hasAccess(long userId) {
        if (!required() || redeemed.contains(userId)) return true;
        return users.findById(userId).map(u -> "admin".equalsIgnoreCase(u.getRole())).orElse(false);
    }

    /**
     * [1-2] 로그인한 계정이 초대 코드를 입력해 서비스 사용 자격을 얻음
     *
     * 이미 자격이 있으면 아무것도 하지 않는다 (코드를 더 소진하지 않음). 이메일이 지정된 코드는 계정의 이메일과 같을 때만 쓸 수 있다.
     * 그 외에는 가입 때와 같은 원자적 소진을 쓴다.
     *
     * @throws dev.abandoned.aigame.common.ApiException 403 (INVITE_INVALID) 코드를 쓸 수 없을 때, 401 계정이 없을 때
     */
    @Transactional
    public void redeem(String code, long userId) {
        var user = users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Account no longer exists."));
        if (uses.existsById(userId)) return;
        if (code == null || code.isBlank()) throw invalid();
        consume(code, user.getEmail(), userId);
    }

    /**
     * [1-3] 로그인한 계정이 관리자에게 초대 코드를 요청
     *
     * 가입 신청과 같은 대기 목록에 들어가고, 이미 같은 이메일의 대기, 승인 신청이 있으면 새로 만들지 않는다. 항상 예외 없이 끝난다.
     * 이미 계정이 있어도 접수.
     */
    @Transactional
    public void requestFromAccount(String email, String note) {
        upsertRequest(email, clip(note, NOTE_MAX));
    }

    /**
     * [2] 가입 전 코드 사용 가능 여부 점검 (읽기 전용, 소진하지 않음)
     *
     * 코드가 비어 있으면 통과 (코드는 가입 뒤에 입력해도 된다). 코드가 있으면 필수 설정과 무관하게 검증한다.
     *
     * @throws dev.abandoned.aigame.common.ApiException 403 (INVITE_INVALID) 없는 코드, 폐기, 만료, 소진, 이메일 불일치 모두 같은 응답
     */
    @Transactional(readOnly = true)
    public void assertUsable(String code, String email) {
        if (code == null || code.isBlank()) return;
        InviteCode found = codes.findByCodeHash(hash(normalize(code))).orElseThrow(InviteService::invalid);
        long now = System.currentTimeMillis();
        boolean usable = !found.isRevoked() && found.getUsedCount() < found.getMaxUses()
                && (found.getExpiresAt() == null || found.getExpiresAt() > now)
                && (found.getEmail() == null || found.getEmail().equalsIgnoreCase(email));
        if (!usable) throw invalid();
    }

    /**
     * [3] 가입한 계정으로 코드 1회 소진 (원자적, 사용 기록 저장)
     *
     * 코드가 비어 있으면 아무것도 하지 않는다. 호출한 트랜잭션에 참여하므로 실패하면 계정 생성도 함께 되돌려진다.
     * 소진은 조건부 UPDATE 한 번이라 동시에 같은 코드를 써도 허용 횟수를 넘지 않는다.
     *
     * @throws dev.abandoned.aigame.common.ApiException 403 (INVITE_INVALID) 그 사이에 사용할 수 없게 된 경우
     */
    @Transactional
    public void consume(String code, String email, long userId) {
        if (code == null || code.isBlank()) return;
        String hashed = hash(normalize(code));
        long now = System.currentTimeMillis();
        if (codes.consume(hashed, now, email) == 0) throw invalid();
        InviteCode used = codes.findByCodeHash(hashed).orElseThrow(InviteService::invalid);
        uses.save(new InviteUse(userId, used.getId(), now));
        markRedeemed(userId);
    }

    /** [2-1] 커밋된 뒤에 메모리 집합에 추가 (롤백된 소진이 자격을 남기지 않도록) */
    private void markRedeemed(long userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            redeemed.add(userId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                redeemed.add(userId);
            }
        });
    }

    /**
     * [4] 초대 코드 발급
     *
     * 무작위 코드를 만들어 해시만 저장하고, 원문은 반환값으로만 돌려준다.
     *
     * @param email 지정하면 그 이메일로만 사용 가능 (null 이면 누구나)
     * @param expiresAt 만료 시각 (epoch ms), null 이면 만료 없음
     * @param createdBy 발급한 관리자 id (null 허용)
     * @return 원문 코드를 담은 결과 (한 번만 확인 가능)
     */
    @Transactional
    public Issued issue(String note, String email, int maxUses, Long expiresAt, Long createdBy) {
        if (maxUses < 1) throw new ApiException(HttpStatus.BAD_REQUEST, "maxUses: Expected a positive number");
        String raw = generate();
        InviteCode saved = codes.save(new InviteCode(hash(raw), clip(note, 100), email, maxUses, expiresAt, createdBy, System.currentTimeMillis()));
        return new Issued(saved.getId(), format(raw), expiresAt);
    }

    /** [5] 최신 발급순 초대 코드 목록 */
    @Transactional(readOnly = true)
    public List<InviteCode> list() {
        return codes.findAllByOrderByIdDesc();
    }

    /**
     * [6] 초대 코드 폐기
     *
     * @throws dev.abandoned.aigame.common.ApiException 404 코드가 없을 때
     */
    @Transactional
    public void revoke(long id) {
        codes.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "초대 코드를 찾을 수 없습니다.")).revoke();
    }

    /**
     * [7] 가입 신청 접수 (공개 엔드포인트용)
     *
     * 이미 가입한 이메일, 이미 승인된 이메일은 아무것도 바꾸지 않고, 대기 중이면 메모만 갱신, 거절된 신청은 다시 대기로 돌린다.
     * 어느 경우에도 예외 없이 끝나 이메일 가입 여부와 신청 상태를 알 수 없게 한다.
     * 동시 신청으로 유니크 제약에 걸려도 조용히 넘어간다.
     */
    @Transactional
    public void request(String email, String note) {
        if (users.findByEmail(email).isPresent()) return;
        upsertRequest(email, clip(note, NOTE_MAX));
    }

    /** [5-1] 신청 저장 (없으면 새로, 대기면 메모 갱신, 거절됐으면 다시 대기로, 승인됐으면 그대로) */
    private void upsertRequest(String email, String cleaned) {
        try {
            SignupRequest existing = requests.findByEmail(email).orElse(null);
            if (existing == null) {
                requests.saveAndFlush(new SignupRequest(email, cleaned, System.currentTimeMillis()));
            } else if (SignupRequest.REJECTED.equals(existing.getStatus())) {
                existing.reopen(cleaned);
            } else if (SignupRequest.PENDING.equals(existing.getStatus())) {
                existing.updateNote(cleaned);
            }
        } catch (DataIntegrityViolationException e) {
            log.debug("Concurrent signup request for {}", email);
        }
    }

    /** [8] 상태별 가입 신청 목록 (오래된 순) */
    @Transactional(readOnly = true)
    public List<SignupRequest> requests(String status) {
        return requests.findByStatusOrderByCreatedAtAsc(status);
    }

    /**
     * [9] 가입 신청 승인: 그 이메일에 묶인 1회용 코드를 발급하고 메일로 보낸다
     *
     * 메일 발송이 실패하면 코드 발급과 승인이 함께 취소된다.
     * 발급한 코드를 신청에 연결한다. 메일이 실패하면 예외로 트랜잭션 전체를 되돌린다.
     *
     * @throws dev.abandoned.aigame.common.ApiException 404 신청 없음, 409 이미 승인됨, 502 메일 발송 실패
     */
    @Transactional
    public Issued approve(long requestId, long adminId) {
        SignupRequest req = load(requestId);
        if (SignupRequest.APPROVED.equals(req.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "이미 승인된 신청입니다.");
        long now = System.currentTimeMillis();
        long expiresAt = now + Duration.ofDays(invite.getCodeTtlDays()).toMillis();
        Issued issued = issue("신청 승인: " + req.getEmail(), req.getEmail(), 1, expiresAt, adminId);
        req.markApproved(issued.id(), adminId, now);
        try {
            mailer.send(req.getEmail(), issued.code(), expiresAt);
        } catch (RuntimeException e) {
            log.error("Could not send the invite mail to {}: {}", req.getEmail(), e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "초대 메일 발송에 실패했습니다. 잠시 후 다시 시도해 주세요.");
        }
        return issued;
    }

    /**
     * [10] 가입 신청 거절 (상대에게 메일을 보내지 않음)
     *
     * @throws dev.abandoned.aigame.common.ApiException 404 신청 없음, 409 이미 승인됨
     */
    @Transactional
    public void reject(long requestId, long adminId) {
        SignupRequest req = load(requestId);
        if (SignupRequest.APPROVED.equals(req.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "이미 승인된 신청입니다.");
        req.markRejected(adminId, System.currentTimeMillis());
    }

    /** [11] 신청 조회 (없으면 404) */
    private SignupRequest load(long id) {
        return requests.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "가입 신청을 찾을 수 없습니다."));
    }

    /** [12] 무작위 코드 16자 생성 (하이픈 없는 정규화된 형태) */
    private static String generate() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    /** [13] 4자씩 하이픈으로 나눈 표시 형식 */
    private static String format(String raw) {
        return raw.replaceAll("(.{4})(?=.)", "$1-");
    }

    /** [14] 입력 정규화: 대문자로 바꾸고 영문 숫자 외의 글자(하이픈, 공백)를 제거 */
    static String normalize(String code) {
        return code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /** [15] 정규화된 코드의 SHA-256 hex 해시 */
    private static String hash(String normalized) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 은 모든 JVM 필수 알고리즘
        }
    }

    /** [16] 앞뒤 공백을 제거하고 최대 길이로 자름 (null 은 빈 문자열) */
    private static String clip(String text, int max) {
        String t = text == null ? "" : text.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** [17] 코드 오류 응답 (이유를 구분하지 않음) */
    private static ApiException invalid() {
        return ApiException.of(HttpStatus.FORBIDDEN, "error.invite_invalid", INVITE_INVALID);
    }
}
