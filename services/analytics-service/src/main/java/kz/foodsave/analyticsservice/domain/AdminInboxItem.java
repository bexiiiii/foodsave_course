package kz.foodsave.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "admin_inbox", schema = "analytics")
public class AdminInboxItem {

    public enum Status { OPEN, ACKED, RESOLVED, DISMISSED }
    public enum Severity { INFO, WARNING, CRITICAL }

    @Id
    private UUID id;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(nullable = false, length = 16)
    private String severity;

    @Column(name = "resource_type", length = 64)
    private String resourceType;

    @Column(name = "resource_id")
    private UUID resourceId;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(columnDefinition = "text")
    private String body;

    @Column(name = "assigned_to")
    private UUID assignedTo;

    @Column(nullable = false, length = 16)
    private String status = Status.OPEN.name();

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(columnDefinition = "text")
    private String note;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String metadata;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AdminInboxItem() {}

    public AdminInboxItem(String eventType, Severity severity, String resourceType, UUID resourceId,
                          String title, String body, String metadataJson) {
        this.id = UUID.randomUUID();
        this.eventType = eventType;
        this.severity = severity.name();
        this.resourceType = resourceType;
        this.resourceId = resourceId;
        this.title = title;
        this.body = body;
        this.metadata = metadataJson;
        this.createdAt = Instant.now();
    }

    public void ack(UUID by, String note) {
        this.status = Status.ACKED.name();
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
        this.note = note;
    }

    public void resolve(UUID by, String note) {
        this.status = Status.RESOLVED.name();
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
        this.note = note;
    }

    public void dismiss(UUID by, String note) {
        this.status = Status.DISMISSED.name();
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
        this.note = note;
    }

    public UUID getId() { return id; }
    public String getEventType() { return eventType; }
    public Severity getSeverity() { return Severity.valueOf(severity); }
    public String getResourceType() { return resourceType; }
    public UUID getResourceId() { return resourceId; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public Status getStatus() { return Status.valueOf(status); }
    public Instant getCreatedAt() { return createdAt; }
    public String getMetadata() { return metadata; }
}
