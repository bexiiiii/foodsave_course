package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "platform_audit", schema = "admin_platform")
public class PlatformAudit {

    @Id
    private UUID id;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_role", nullable = false, length = 50)
    private String actorRole;

    @Column(nullable = false, length = 100)
    private String action;

    @Column(name = "resource_type", nullable = false, length = 100)
    private String resourceType;

    @Column(name = "resource_id", length = 128)
    private String resourceId;

    @Column(name = "before_data", columnDefinition = "text")
    private String beforeData;

    @Column(name = "after_data", columnDefinition = "text")
    private String afterData;

    @Column(columnDefinition = "text")
    private String comment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    /** Имя администратора на момент действия (из admin_users). */
    @Column(name = "actor_name", length = 255)
    private String actorName;

    /** Роль админки на момент действия (admin_roles.name). */
    @Column(name = "actor_role_name", length = 64)
    private String actorRoleName;

    /** CREATE | UPDATE | DELETE | STATUS | ACCESS — для фильтра «Тип действия». */
    @Column(name = "action_kind", length = 16)
    private String actionKind;

    @Column(name = "source_service", length = 64)
    private String sourceService;

    @Column(name = "source_id", length = 64)
    private String sourceId;

    @Column(nullable = false)
    private boolean success = true;

    protected PlatformAudit() {}

    public PlatformAudit(UUID actorId, String actorRole, String action, String resourceType,
                         String resourceId, String beforeData, String afterData, String comment) {
        this.id = UUID.randomUUID();
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.action = action;
        this.resourceType = resourceType;
        this.resourceId = resourceId;
        this.beforeData = beforeData;
        this.afterData = afterData;
        this.comment = comment;
        this.createdAt = Instant.now();
    }

    public PlatformAudit withActor(String name, String roleName) {
        this.actorName = name;
        this.actorRoleName = roleName;
        return this;
    }

    public PlatformAudit withSource(String service, String sourceId, Instant occurredAt) {
        this.sourceService = service;
        this.sourceId = sourceId;
        if (occurredAt != null) this.createdAt = occurredAt;
        return this;
    }

    public PlatformAudit withOutcome(boolean success) {
        this.success = success;
        return this;
    }

    public PlatformAudit withKind(String kind) {
        this.actionKind = kind;
        return this;
    }

    public UUID getId() { return id; }
    public String getActorName() { return actorName; }
    public String getActorRoleName() { return actorRoleName; }
    public String getActionKind() { return actionKind; }
    public String getSourceService() { return sourceService; }
    public boolean isSuccess() { return success; }
    public UUID getActorId() { return actorId; }
    public String getActorRole() { return actorRole; }
    public String getAction() { return action; }
    public String getResourceType() { return resourceType; }
    public String getResourceId() { return resourceId; }
    public String getBeforeData() { return beforeData; }
    public String getAfterData() { return afterData; }
    public String getComment() { return comment; }
    public Instant getCreatedAt() { return createdAt; }
}
