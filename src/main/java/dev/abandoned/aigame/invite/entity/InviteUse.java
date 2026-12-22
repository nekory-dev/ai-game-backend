package dev.abandoned.aigame.invite.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 어느 계정이 어느 초대 코드로 가입했는지의 기록 (invite_use, 계정당 한 번). */
@Entity
@Table(name = "invite_use")
public class InviteUse {

    @Id
    @Column(name = "user_id")
    private long userId;

    @Column(name = "invite_id", nullable = false)
    private long inviteId;

    @Column(name = "used_at", nullable = false)
    private long usedAt;

    protected InviteUse() {}

    public InviteUse(long userId, long inviteId, long usedAt) {
        this.userId = userId;
        this.inviteId = inviteId;
        this.usedAt = usedAt;
    }

    public long getUserId() { return userId; }
    public long getInviteId() { return inviteId; }
    public long getUsedAt() { return usedAt; }
}
