package dev.abandoned.aigame.game.session.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;

/** 계정 단위 해금 엔티티 (user_unlock). 이스터에그는 해당 사용자의 어느 게임에서든 호감도 1000 도달 시 해금. */
@Entity
@Table(name = "user_unlock")
@IdClass(UserUnlock.Key.class)
public class UserUnlock {

    public static final String EASTER_EGG_NOA = "EASTER_EGG_NOA";
    public static final String EASTER_EGG_ROWAN = "EASTER_EGG_ROWAN";

    /** user_unlock 복합 키 (사용자 id + 해금 키). */
    public static class Key implements Serializable {
        private long userId;
        private String unlockKey;

        public Key() {}
        public Key(long userId, String unlockKey) { this.userId = userId; this.unlockKey = unlockKey; }

        /**
         * [1] 사용자 id 와 해금 키가 모두 같으면 동일 키로 판정
         */
        @Override public boolean equals(Object o) { return o instanceof Key k && k.userId == userId && Objects.equals(k.unlockKey, unlockKey); }
        /**
         * [2] 사용자 id 와 해금 키 기반 해시 계산
         */
        @Override public int hashCode() { return Objects.hash(userId, unlockKey); }
    }

    @Id
    @Column(name = "user_id")
    private long userId;

    @Id
    @Column(name = "unlock_key", length = 32)
    private String unlockKey;

    @Column(nullable = false)
    private long createdAt;

    protected UserUnlock() {}

    public UserUnlock(long userId, String unlockKey) {
        this.userId = userId;
        this.unlockKey = unlockKey;
        this.createdAt = System.currentTimeMillis();
    }

    public String getUnlockKey() { return unlockKey; }
    public long getCreatedAt() { return createdAt; }
}
