package dev.abandoned.aigame.invite.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 가입 신청 엔티티 (signup_request). 이메일당 하나이며, 승인되면 그 이메일에 묶인 초대 코드가 발급된다. */
@Entity
@Table(name = "signup_request")
public class SignupRequest {

    public static final String PENDING = "pending";
    public static final String APPROVED = "approved";
    public static final String REJECTED = "rejected";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(nullable = false, length = 200)
    private String note;

    @Column(nullable = false, length = 16)
    private String status = PENDING;

    @Column(name = "invite_id")
    private Long inviteId;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Long decidedAt;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    protected SignupRequest() {}

    public SignupRequest(String email, String note, long createdAt) {
        this.email = email;
        this.note = note;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getNote() { return note; }
    public String getStatus() { return status; }
    public Long getInviteId() { return inviteId; }
    public Long getDecidedBy() { return decidedBy; }
    public Long getDecidedAt() { return decidedAt; }
    public long getCreatedAt() { return createdAt; }

    /** [1] 승인 처리 (발급한 코드 연결) */
    public void markApproved(long inviteId, long adminId, long now) {
        this.status = APPROVED;
        this.inviteId = inviteId;
        this.decidedBy = adminId;
        this.decidedAt = now;
    }

    /** [2] 거절 처리 */
    public void markRejected(long adminId, long now) {
        this.status = REJECTED;
        this.decidedBy = adminId;
        this.decidedAt = now;
    }

    /** [3] 거절된 신청을 다시 대기 상태로 되돌리고 메모 갱신 (같은 이메일의 재신청) */
    public void reopen(String note) {
        this.status = PENDING;
        this.note = note;
        this.inviteId = null;
        this.decidedBy = null;
        this.decidedAt = null;
    }

    /** [4] 대기 중인 신청의 메모만 갱신 */
    public void updateNote(String note) { this.note = note; }
}
