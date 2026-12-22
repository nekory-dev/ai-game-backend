package dev.abandoned.aigame.admin;

import dev.abandoned.aigame.admin.AdminDtos.AdminMe;
import dev.abandoned.aigame.admin.AdminDtos.AuditRow;
import dev.abandoned.aigame.admin.AdminDtos.GrantBody;
import dev.abandoned.aigame.admin.AdminDtos.InviteBody;
import dev.abandoned.aigame.admin.AdminDtos.InviteRow;
import dev.abandoned.aigame.admin.AdminDtos.IssuedInvite;
import dev.abandoned.aigame.admin.AdminDtos.LedgerRow;
import dev.abandoned.aigame.admin.AdminDtos.MessageRow;
import dev.abandoned.aigame.admin.AdminDtos.RefundBody;
import dev.abandoned.aigame.admin.AdminDtos.RequestRow;
import dev.abandoned.aigame.admin.AdminDtos.SessionRow;
import dev.abandoned.aigame.admin.AdminDtos.UsageSummary;
import dev.abandoned.aigame.admin.AdminDtos.UserCredits;
import dev.abandoned.aigame.admin.AdminDtos.UserRow;
import dev.abandoned.aigame.auth.dto.Credentials;
import dev.abandoned.aigame.auth.entity.User;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.entity.LedgerType;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.invite.entity.InviteCode;
import dev.abandoned.aigame.invite.entity.SignupRequest;
import dev.abandoned.aigame.invite.repository.SignupRequestRepository;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.payment.dto.PaymentDtos.OrderView;
import dev.abandoned.aigame.payment.dto.PaymentDtos.RefundResult;
import dev.abandoned.aigame.payment.service.PaymentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 API (/api/admin). 접근 제어는 {@link AdminAuthFilter} 가 담당하므로 로그인과 로그아웃을 뺀 모든 메서드는 인증된
 * 관리자만 도달한다. 변경은 모두 감사 로그를 남기고, 본문 열람은 로그를 남긴 뒤에만 응답한다. 응답에 비밀 값은 없다
 * (초대 코드 원문은 발급 응답에서 한 번만).
 */
@RestController
@RequestMapping("/api/admin")
class AdminController {

    private static final Set<String> STATUSES = Set.of(SignupRequest.PENDING, SignupRequest.APPROVED, SignupRequest.REJECTED);

    private final AdminAccountService accounts;
    private final AdminJwt jwt;
    private final InviteService invites;
    private final SignupRequestRepository signupRequests;
    private final AuditService audit;
    private final AdminQueryService queries;
    private final UserRepository users;
    private final AppProperties props;
    private final PaymentService payments;
    private final CreditService credits;

    AdminController(AdminAccountService accounts, AdminJwt jwt, InviteService invites, SignupRequestRepository signupRequests,
                    AuditService audit, AdminQueryService queries, UserRepository users, AppProperties props,
                    PaymentService payments, CreditService credits) {
        this.payments = payments;
        this.credits = credits;
        this.accounts = accounts;
        this.jwt = jwt;
        this.invites = invites;
        this.signupRequests = signupRequests;
        this.audit = audit;
        this.queries = queries;
        this.users = users;
        this.props = props;
    }

    /**
     * [1] POST /api/admin/auth/login - 관리자 로그인
     *
     * 성공과 실패 모두 감사 로그에 남기고(실패는 시도한 이메일만), 성공하면 관리자 세션 쿠키를 발급한다.
     */
    @PostMapping("/auth/login")
    ResponseEntity<AdminMe> login(@Valid @RequestBody Credentials body, HttpServletRequest req) {
        User admin;
        try {
            admin = accounts.login(body.email(), body.password());
        } catch (ApiException e) {
            audit.record(0, "login.fail", "user", null, body.email(), ip(req));
            throw e;
        }
        audit.record(admin.getId(), "login", "user", admin.getId().toString(), null, ip(req));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, jwt.loginCookie(admin.getId())).body(new AdminMe(admin.getId(), admin.getEmail()));
    }

    /** [2] POST /api/admin/auth/logout - 관리자 세션 쿠키 삭제 */
    @PostMapping("/auth/logout")
    ResponseEntity<Map<String, Boolean>> logout() {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, jwt.clearCookie()).body(Map.of("ok", true));
    }

    /** [3] GET /api/admin/auth/me - 현재 관리자 */
    @GetMapping("/auth/me")
    AdminMe me(HttpServletRequest req) {
        User admin = users.findById(AdminAuthFilter.adminOf(req)).orElseThrow();
        return new AdminMe(admin.getId(), admin.getEmail());
    }

    /**
     * [4] GET /api/admin/signup-requests - 가입 신청 목록
     *
     * @param status pending(기본), approved, rejected
     * @throws ApiException 400 알 수 없는 상태
     */
    @GetMapping("/signup-requests")
    List<RequestRow> signupRequests(@RequestParam(name = "status", defaultValue = "pending") String status) {
        if (!STATUSES.contains(status)) throw new ApiException(HttpStatus.BAD_REQUEST, "status: Invalid option");
        return invites.requests(status).stream().map(r -> new RequestRow(r.getId(), r.getEmail(), r.getNote(), r.getStatus(), r.getInviteId(),
                r.getDecidedAt(), r.getCreatedAt())).toList();
    }

    /**
     * [5] POST /api/admin/signup-requests/{id}/approve - 가입 신청 승인
     *
     * 코드를 만들어 신청한 이메일로 보낸다. 응답에는 코드를 싣지 않는다 (메일이 실패하면 승인이 취소됨).
     */
    @PostMapping("/signup-requests/{id}/approve")
    Map<String, Object> approve(@PathVariable long id, HttpServletRequest req) {
        String email = signupRequests.findById(id).map(SignupRequest::getEmail).orElse(null);
        var issued = invites.approve(id, AdminAuthFilter.adminOf(req));
        audit.record(AdminAuthFilter.adminOf(req), "signup.approve", "signup_request", Long.toString(id), email, ip(req));
        return Map.of("ok", true, "expiresAt", issued.expiresAt());
    }

    /** [6] POST /api/admin/signup-requests/{id}/reject - 가입 신청 거절 (상대에게 메일을 보내지 않음) */
    @PostMapping("/signup-requests/{id}/reject")
    Map<String, Boolean> reject(@PathVariable long id, HttpServletRequest req) {
        String email = signupRequests.findById(id).map(SignupRequest::getEmail).orElse(null);
        invites.reject(id, AdminAuthFilter.adminOf(req));
        audit.record(AdminAuthFilter.adminOf(req), "signup.reject", "signup_request", Long.toString(id), email, ip(req));
        return Map.of("ok", true);
    }

    /** [7] GET /api/admin/invites - 초대 코드 목록 (해시와 원문은 포함하지 않음) */
    @GetMapping("/invites")
    List<InviteRow> invites() {
        long now = System.currentTimeMillis();
        return invites.list().stream().map(c -> new InviteRow(c.getId(), c.getNote(), c.getEmail(), c.getMaxUses(), c.getUsedCount(),
                c.getExpiresAt(), c.isRevoked(), c.getCreatedAt(), stateOf(c, now))).toList();
    }

    /**
     * [8] POST /api/admin/invites - 초대 코드 발급
     *
     * @return 코드 원문 (이 응답이 유일한 확인 기회)
     * @throws ApiException 400 사용 횟수가 1~100 이 아니거나 유효 기간이 1~365일이 아닐 때
     */
    @PostMapping("/invites")
    IssuedInvite issue(@Valid @RequestBody InviteBody body, HttpServletRequest req) {
        int maxUses = body.maxUses() == null ? 1 : body.maxUses();
        int ttlDays = body.ttlDays() == null ? props.getInvite().getCodeTtlDays() : body.ttlDays();
        if (maxUses < 1 || maxUses > 100) throw new ApiException(HttpStatus.BAD_REQUEST, "maxUses: Expected a number from 1 to 100");
        if (ttlDays < 1 || ttlDays > 365) throw new ApiException(HttpStatus.BAD_REQUEST, "ttlDays: Expected a number from 1 to 365");
        long adminId = AdminAuthFilter.adminOf(req);
        var issued = invites.issue(body.note(), body.email(), maxUses, System.currentTimeMillis() + Duration.ofDays(ttlDays).toMillis(), adminId);
        audit.record(adminId, "invite.issue", "invite", Long.toString(issued.id()),
                "note=" + (body.note() == null ? "" : body.note()) + ", email=" + body.email() + ", maxUses=" + maxUses, ip(req));
        return new IssuedInvite(issued.id(), issued.code(), issued.expiresAt());
    }

    /** [9] DELETE /api/admin/invites/{id} - 초대 코드 폐기 (이미 가입한 계정에는 영향 없음) */
    @DeleteMapping("/invites/{id}")
    Map<String, Boolean> revoke(@PathVariable long id, HttpServletRequest req) {
        invites.revoke(id);
        audit.record(AdminAuthFilter.adminOf(req), "invite.revoke", "invite", Long.toString(id), null, ip(req));
        return Map.of("ok", true);
    }

    /** [10] GET /api/admin/users - 계정 목록 (이메일 부분 일치 검색, 최신 가입순) */
    @GetMapping("/users")
    List<UserRow> users(@RequestParam(name = "q", defaultValue = "") String q, @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return queries.users(q, limit);
    }

    /** [11] POST /api/admin/users/{id}/disable - 계정 비활성화 (관리자 계정은 409) */
    @PostMapping("/users/{id}/disable")
    Map<String, Boolean> disable(@PathVariable long id, HttpServletRequest req) {
        User user = accounts.setDisabled(id, true);
        audit.record(AdminAuthFilter.adminOf(req), "user.disable", "user", Long.toString(id), user.getEmail(), ip(req));
        return Map.of("ok", true);
    }

    /** [12] POST /api/admin/users/{id}/enable - 계정 복구 */
    @PostMapping("/users/{id}/enable")
    Map<String, Boolean> enable(@PathVariable long id, HttpServletRequest req) {
        User user = accounts.setDisabled(id, false);
        audit.record(AdminAuthFilter.adminOf(req), "user.enable", "user", Long.toString(id), user.getEmail(), ip(req));
        return Map.of("ok", true);
    }

    /** [13] GET /api/admin/usage/summary - 이번 달 합계와 한도, 일별 사용량 (원, 추정치) */
    @GetMapping("/usage/summary")
    UsageSummary usage(@RequestParam(name = "days", defaultValue = "30") int days) {
        var budget = props.getBudget();
        return new UsageSummary(queries.monthPlayersKrw(), budget.getMonthlyTotalKrw(), budget.getDailyUserKrw(), budget.getUsdKrwRate(), queries.usageByDay(days));
    }

    /** [14] GET /api/admin/audit - 최근 감사 로그 (최대 200건) */
    @GetMapping("/audit")
    List<AuditRow> audit(@RequestParam(name = "limit", defaultValue = "100") int limit) {
        return audit.recent(limit).stream().map(a -> new AuditRow(a.getId(), a.getAdminUserId(), a.getAction(), a.getTargetType(), a.getTargetId(),
                a.getDetail(), a.getIp(), a.getCreatedAt())).toList();
    }

    /** [15] GET /api/admin/users/{id}/sessions - 계정의 게임 목록 (본문은 포함하지 않음) */
    @GetMapping("/users/{id}/sessions")
    List<SessionRow> sessions(@PathVariable long id) {
        return queries.sessionsOf(id);
    }

    /**
     * [16] GET /api/admin/users/{id}/sessions/{sid}/messages - 대화 원문 열람
     *
     * 사유(4자 이상)가 필수이고, 감사 로그를 먼저 남긴 뒤에만 본문을 읽는다. 로그에는 사유만 남고 본문은 남지 않는다.
     *
     * @throws ApiException 400 사유 부족, 404 그 계정의 세션이 아님
     */
    @GetMapping("/users/{id}/sessions/{sid}/messages")
    List<MessageRow> messages(@PathVariable long id, @PathVariable String sid, @RequestParam(name = "reason", defaultValue = "") String reason,
                              @RequestParam(name = "limit", defaultValue = "200") int limit, HttpServletRequest req) {
        String why = reason.trim();
        if (why.length() < 4) throw new ApiException(HttpStatus.BAD_REQUEST, "reason: Expected at least 4 characters");
        if (!queries.ownsSession(id, sid)) throw new ApiException(HttpStatus.NOT_FOUND, "게임을 찾을 수 없습니다.");
        audit.record(AdminAuthFilter.adminOf(req), "story.read", "session", sid, "user=" + id + ", reason=" + why, ip(req));
        return queries.messages(sid, limit);
    }

    /** [17] 초대 코드의 현재 상태: revoked, expired, used, active */
    private static String stateOf(InviteCode c, long now) {
        if (c.isRevoked()) return "revoked";
        if (c.getExpiresAt() != null && c.getExpiresAt() <= now) return "expired";
        if (c.getUsedCount() >= c.getMaxUses()) return "used";
        return "active";
    }

    private static String ip(HttpServletRequest req) {
        return req.getRemoteAddr();
    }

    /** [18] GET /api/admin/payments - 결제 주문 목록 (status 로 거르기, 최신순) */
    @GetMapping("/payments")
    List<OrderView> payments(@RequestParam(name = "status", defaultValue = "") String status, @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return payments.orders(status, limit);
    }

    /** [19] POST /api/admin/payments/{orderId}/refund - 환불 (크레딧 회수, 결제사 취소). 시도는 결과와 상관없이 감사 로그에 남긴다. */
    @PostMapping("/payments/{orderId}/refund")
    RefundResult refund(@PathVariable String orderId, @Valid @RequestBody RefundBody body, HttpServletRequest req) {
        long adminId = AdminAuthFilter.adminOf(req);
        String detail = "amountKrw=" + body.amountKrw() + ", reason=" + (body.reason() == null ? "" : body.reason());
        audit.record(adminId, "payment.refund", "order", orderId, detail, ip(req));
        return payments.refund(adminId, orderId, body.amountKrw(), body.reason());
    }

    /** [20] GET /api/admin/users/{id}/credits - 계정의 크레딧 잔액과 원장 (최근 100건) */
    @GetMapping("/users/{id}/credits")
    UserCredits userCredits(@PathVariable long id) {
        users.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found."));
        var rows = credits.history(id, 100).stream().map(e -> new LedgerRow(e.getId(), e.getDeltaCredits(), e.getType().name(), e.getRefType(), e.getRefId(),
                e.getBalanceAfter(), e.getMemo(), e.getCreatedAt())).toList();
        return new UserCredits(id, credits.balance(id), rows);
    }

    /** [21] POST /api/admin/users/{id}/credits - 크레딧 수동 지급 (감사 로그를 먼저 남김) */
    @PostMapping("/users/{id}/credits")
    UserCredits grant(@PathVariable long id, @Valid @RequestBody GrantBody body, HttpServletRequest req) {
        users.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found."));
        audit.record(AdminAuthFilter.adminOf(req), "credit.grant", "user", Long.toString(id),
                "amountCredits=" + body.amountCredits() + ", memo=" + (body.memo() == null ? "" : body.memo()), ip(req));
        credits.credit(id, body.amountCredits(), LedgerType.ADJUST, "admin", java.util.UUID.randomUUID().toString(), body.memo());
        return userCredits(id);
    }
}
