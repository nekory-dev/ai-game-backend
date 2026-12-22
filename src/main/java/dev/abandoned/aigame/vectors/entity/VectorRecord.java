package dev.abandoned.aigame.vectors.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** 장기 기억 엔티티 (vectors). 대화 한 턴의 본문과 int8 양자화 임베딩. */
@Entity
@Table(name = "vectors")
public class VectorRecord {

    @EmbeddedId
    private VectorRecordId id;

    /** user | model | turn */
    @Column(nullable = false)
    private String role;

    @Column(nullable = false, columnDefinition = "mediumtext")
    private String content;

    /** int8 양자화 임베딩 (차원당 1바이트). */
    @Column(nullable = false, columnDefinition = "blob")
    private byte[] embedding;

    /** 역양자화 스케일 (값 = 바이트 * scale). */
    @Column(nullable = false)
    private double scale;

    /** 클라이언트가 보낸 턴 시각 (epoch ms). */
    @Column(name = "timestamp", nullable = false)
    private long recordedAt;

    protected VectorRecord() {}

    public VectorRecord(VectorRecordId id, String role, String content, byte[] embedding, double scale, long recordedAt) {
        this.id = id;
        this.role = role;
        this.content = content;
        this.embedding = embedding;
        this.scale = scale;
        this.recordedAt = recordedAt;
    }

    public VectorRecordId getId() { return id; }
    public String getRole() { return role; }
    public String getContent() { return content; }
    public byte[] getEmbedding() { return embedding; }
    public double getScale() { return scale; }
    public long getRecordedAt() { return recordedAt; }
}
