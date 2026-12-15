package kz.foodsave.reviewservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "review_reports", schema = "reviews")
public class ReviewReport {

    @Id
    private UUID id;

    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @Column(name = "reporter_id", nullable = false)
    private UUID reporterId;

    @Column(name = "reporter_role", nullable = false, length = 16)
    private String reporterRole;

    @Column(nullable = false, length = 32)
    private String reason;

    @Column(columnDefinition = "text")
    private String comment;

    @Column(nullable = false, length = 16)
    private String status = "OPEN";   // OPEN, DISMISSED, ACTIONED

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected ReviewReport() {}

    public ReviewReport(UUID reviewId, UUID reporterId, String reporterRole, String reason, String comment) {
        this.id = UUID.randomUUID();
        this.reviewId = reviewId;
        this.reporterId = reporterId;
        this.reporterRole = reporterRole;
        this.reason = reason;
        this.comment = comment;
        this.status = "OPEN";
        this.createdAt = Instant.now();
    }

    public void resolve(String status, UUID by) {
        this.status = status;
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getReviewId() { return reviewId; }
    public UUID getReporterId() { return reporterId; }
    public String getReporterRole() { return reporterRole; }
    public String getReason() { return reason; }
    public String getComment() { return comment; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
