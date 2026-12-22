package dev.abandoned.aigame.admin;

import dev.abandoned.aigame.auth.dto.Credentials;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 관리자 API 의 응답과 요청 모양. 비밀(비밀번호 해시, 코드 해시와 원문)은 발급 응답을 제외하고 어떤 응답에도 넣지 않는다. */
final class AdminDtos {
    private AdminDtos() {}

    record AdminMe(long id, String email) {}

    record UserRow(long id, String email, String role, boolean emailVerified, boolean disabled, boolean invited, long createdAt, Long lastPlayedAt,
                   long todayKrw, long monthKrw, String nickname, String tag) {}

    record RequestRow(long id, String email, String note, String status, Long inviteId, Long decidedAt, long createdAt) {}

    record InviteRow(long id, String note, String email, int maxUses, int usedCount, Long expiresAt, boolean revoked, long createdAt, String state) {}

    record IssuedInvite(long id, String code, Long expiresAt) {}

    record InviteBody(
            @Size(max = 100, message = "Too big: expected string to have <=100 characters") String note,
            @Pattern(regexp = Credentials.EMAIL, message = "Invalid email address") String email,
            Integer maxUses,
            Integer ttlDays) {
        InviteBody {
            if (email != null) email = email.trim().toLowerCase();
            if (email != null && email.isEmpty()) email = null;
        }
    }

    record DayUsage(String day, long playersKrw, long adminKrw, long calls) {}

    record UsageSummary(long monthKrw, long monthLimitKrw, long dailyLimitKrw, double rate, java.util.List<DayUsage> days) {}

    record SessionRow(String id, Integer slot, int turnNo, long updatedAt) {}

    record MessageRow(int seq, String role, String content, long createdAt) {}

    record AuditRow(long id, long adminUserId, String action, String targetType, String targetId, String detail, String ip, long createdAt) {}

    record LedgerRow(long id, long deltaCredits, String type, String refType, String refId, long balanceAfter, String memo, long createdAt) {}

    record UserCredits(long userId, long balance, java.util.List<LedgerRow> ledger) {}

    record GrantBody(@Min(value = 1, message = "Too small: expected number to be >=1") @Max(value = 100_000_000, message = "Too big: expected number to be <=100000000") long amountCredits,
                     @Size(max = 200, message = "Too big: expected string to have <=200 characters") String memo) {}

    record RefundBody(@Min(value = 1, message = "Too small: expected number to be >=1") long amountKrw,
                      @Size(max = 200, message = "Too big: expected string to have <=200 characters") String reason) {}
}
