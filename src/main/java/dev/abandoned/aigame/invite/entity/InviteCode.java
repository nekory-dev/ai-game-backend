package dev.abandoned.aigame.invite.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 초대 코드 엔티티 (invite_code). 코드 원문은 저장하지 않고 SHA-256 해시만 보관. */
@Entity
@Table(name = "invite_code")
public class InviteCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(nullable = false, length = 100)
    private String note;

    /** 지정되면 이 이메일로만 사용 가능 (비교는 DB 컬럼의 대소문자 무시 collation). null 이면 누구나. */
    @Column(length = 254)
    private String email;

    @Column(name = "max_uses", nullable = false)
    private int maxUses;

    @Column(name = "used_count", nullable = false)
    private int usedCount;

    /** 만료 시각 (epoch ms), null 이면 만료 없음 */
    @Column(name = "expires_at")
    private Long expiresAt;

    @Column(nullable = false)
    private boolean revoked;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    protected InviteCode() {}

    public InviteCode(String codeHash, String note, String email, int maxUses, Long expiresAt, Long createdBy, long createdAt) {
        this.codeHash = codeHash;
        this.note = note;
        this.email = email;
        this.maxUses = maxUses;
        this.expiresAt = expiresAt;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getCodeHash() { return codeHash; }
    public String getNote() { return note; }
    public String getEmail() { return email; }
    public int getMaxUses() { return maxUses; }
    public int getUsedCount() { return usedCount; }
    public Long getExpiresAt() { return expiresAt; }
    public boolean isRevoked() { return revoked; }
    public Long getCreatedBy() { return createdBy; }
    public long getCreatedAt() { return createdAt; }

    /** [1] 폐기 처리 (이미 쓴 계정에는 영향 없음, 이후 사용만 막음) */
    public void revoke() { this.revoked = true; }
}
