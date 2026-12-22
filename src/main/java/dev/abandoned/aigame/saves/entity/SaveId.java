package dev.abandoned.aigame.saves.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

/** 저장 슬롯 복합 키 (사용자 id + 슬롯 번호). */
@Embeddable
public class SaveId implements Serializable {

    @Column(name = "user_id")
    private long userId;

    /** 슬롯 번호. -1 은 자동 저장. */
    private int slot;

    protected SaveId() {}

    public SaveId(long userId, int slot) {
        this.userId = userId;
        this.slot = slot;
    }

    public long getUserId() { return userId; }
    public int getSlot() { return slot; }

    /** [1] 사용자 id 와 슬롯이 모두 같으면 동일 키로 판정 */
    @Override public boolean equals(Object o) {
        return o instanceof SaveId s && s.userId == userId && s.slot == slot;
    }
    @Override public int hashCode() { return Objects.hash(userId, slot); }
}
