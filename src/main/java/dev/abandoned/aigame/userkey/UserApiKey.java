package dev.abandoned.aigame.userkey;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 이용자가 등록한 API 키의 암호문 (user_api_key). 사용자당 한 건, 평문은 저장하지 않는다. */
@Entity
@Table(name = "user_api_key")
public class UserApiKey {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "ciphertext", nullable = false)
    private byte[] ciphertext;

    @Column(name = "iv", nullable = false)
    private byte[] iv;

    @Column(name = "key_version", nullable = false)
    private int keyVersion;

    @Column(name = "last4", nullable = false, length = 4)
    private String last4;

    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    protected UserApiKey() {}

    public UserApiKey(long userId, ApiKeyVault.Sealed sealed, String last4, long now) {
        this.userId = userId;
        this.createdAt = now;
        replace(sealed, last4, now);
    }

    /** [1] 암호문 교체 (같은 사용자가 키를 다시 등록할 때) */
    public void replace(ApiKeyVault.Sealed sealed, String last4, long now) {
        this.ciphertext = sealed.ciphertext();
        this.iv = sealed.iv();
        this.keyVersion = sealed.keyVersion();
        this.last4 = last4;
        this.updatedAt = now;
    }

    public ApiKeyVault.Sealed sealed() { return new ApiKeyVault.Sealed(ciphertext, iv, keyVersion); }
    public Long getUserId() { return userId; }
    public String getLast4() { return last4; }
    public long getCreatedAt() { return createdAt; }
    public long getUpdatedAt() { return updatedAt; }
}
