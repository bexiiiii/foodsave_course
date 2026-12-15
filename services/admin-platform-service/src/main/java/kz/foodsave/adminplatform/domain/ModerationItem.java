package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "moderation_queue", schema = "admin_platform")
public class ModerationItem {

    public enum Status { OPEN, APPROVED, REJECTED, CHANGES_REQUESTED, ASSIGNED }

    @Id
    private UUID id;

    @Column(name = "object_type", nullable = false, length = 24)
    private String objectType;

    @Column(name = "object_id")
    private UUID objectId;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(columnDefinition = "text")
    private String summary;

    @Column(name = "source_event", length = 64)
    private String sourceEvent;

    @Column(nullable = false, length = 16)
    private String status = Status.OPEN.name();

    @Column(name = "assigned_to")
    private UUID assignedTo;

    @Column(name = "internal_note", columnDefinition = "text")
    private String internalNote;

    @Column(name = "sla_due_at")
    private Instant slaDueAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_comment", columnDefinition = "text")
    private String decisionComment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ModerationItem() {}

    public ModerationItem(String objectType, UUID objectId, String title, String summary,
                          String sourceEvent, Instant slaDueAt) {
        this.id = UUID.randomUUID();
        this.objectType = objectType;
        this.objectId = objectId;
        this.title = title;
        this.summary = summary;
        this.sourceEvent = sourceEvent;
        this.slaDueAt = slaDueAt;
        this.status = Status.OPEN.name();
        this.createdAt = Instant.now();
    }

    public void assign(UUID adminId) {
        this.assignedTo = adminId;
        this.status = Status.ASSIGNED.name();
    }

    public void decide(Status decision, String comment, UUID adminId) {
        this.status = decision.name();
        this.decisionComment = comment;
        this.decidedBy = adminId;
        this.decidedAt = Instant.now();
    }

    public void addNote(String note) { this.internalNote = note; }

    public boolean slaBreached(Instant now) {
        return slaDueAt != null && Status.OPEN.name().equals(status) && now.isAfter(slaDueAt);
    }

    public UUID getId() { return id; }
    public String getObjectType() { return objectType; }
    public UUID getObjectId() { return objectId; }
    public String getTitle() { return title; }
    public String getSummary() { return summary; }
    public String getSourceEvent() { return sourceEvent; }
    public String getStatus() { return status; }
    public UUID getAssignedTo() { return assignedTo; }
    public String getInternalNote() { return internalNote; }
    public Instant getSlaDueAt() { return slaDueAt; }
    public Instant getCreatedAt() { return createdAt; }
    public String getDecisionComment() { return decisionComment; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
}
