package dev.abandoned.aigame.saves.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** 저장 슬롯 하나. {@code data} 는 클라이언트가 보낸 SaveData JSON 문자열을 가공 없이 그대로 보관. */
@Entity
@Table(name = "saves")
public class Save {

    @EmbeddedId
    private SaveId id;

    @Column(nullable = false, columnDefinition = "longtext")
    private String data;

    @Column(nullable = false)
    private long updatedAt;

    protected Save() {}

    public SaveId getId() { return id; }
    public String getData() { return data; }
    public long getUpdatedAt() { return updatedAt; }
}
