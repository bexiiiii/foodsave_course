package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "fraud_signals", schema = "admin_platform")
public class FraudSignal {

    @Id
    private UUID id;

    @Column(name = "subject_type", nullable = false, length = 12)
    private String subjectType;   // USER, PARTNER, DEVICE

    @Column(name = "subject_id", nullable = false, length = 128)
    private String subjectId;

    @Column(nullable = false, length = 64)
    private String reason;

    @Column(nullable = false)
    private int score = 0;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private FraudStatus status = FraudStatus.NEW;

    @Column(columnDefinition = "text")
    private String detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_comment", columnDefinition = "text")
    private String resolutionComment;

    protected FraudSignal() {}

    public FraudSignal(String subjectType, String subjectId, String reason, int score, String detail) {
        this.id = UUID.randomUUID();
        this.subjectType = subjectType;
        this.subjectId = subjectId;
        this.reason = reason;
        this.score = score;
        this.detail = detail;
        this.status = FraudStatus.NEW;
        this.createdAt = Instant.now();
    }

    public void resolve(FraudStatus status, UUID adminId, String comment) {
        this.status = status;
        this.resolvedBy = adminId;
        this.resolvedAt = Instant.now();
        this.resolutionComment = comment;
    }

    public UUID getId() { return id; }
    public String getSubjectType() { return subjectType; }
    public String getSubjectId() { return subjectId; }
    public String getReason() { return reason; }
    public int getScore() { return score; }
    public FraudStatus getStatus() { return status; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
    public UUID getResolvedBy() { return resolvedBy; }
    public Instant getResolvedAt() { return resolvedAt; }
    public String getResolutionComment() { return resolutionComment; }
}
