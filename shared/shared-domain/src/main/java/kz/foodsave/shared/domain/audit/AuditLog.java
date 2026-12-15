package kz.foodsave.shared.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Audit log запись (WHO/WHAT/WHEN). Каждый сервис, выполняющий критичные admin/partner-действия,
 * создаёт таблицу <schema>.audit_log с этой структурой.
 */
@Entity
@Table(name = "audit_log")
@EntityListeners(AuditLogForwarding.Listener.class)
public class AuditLog {

    @Id
    private UUID id;

    @Column(name = "actor_user_id")
    private UUID actorUserId;

    @Column(name = "actor_role", nullable = false, length = 50)
    private String actorRole;

    @Column(nullable = false, length = 100)
    private String action;

    @Column(name = "resource_type", length = 100)
    private String resourceType;

    @Column(name = "resource_id")
    private UUID resourceId;

    // Колонки jsonb: без явного типа Hibernate отправляет строку как varchar,
    // и Postgres отклоняет вставку целиком («is of type jsonb but expression
    // is of type character varying»). Строки сюда кладут уже в виде JSON.
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "before_data", columnDefinition = "jsonb")
    private String beforeData;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "after_data", columnDefinition = "jsonb")
    private String afterData;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", columnDefinition = "text")
    private String userAgent;

    @Column(nullable = false)
    private boolean success;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditLog() {}

    public AuditLog(UUID actorUserId, String actorRole, String action,
                    String resourceType, UUID resourceId,
                    String beforeData, String afterData,
                    String ipAddress, String userAgent, boolean success) {
        this.id = UUID.randomUUID();
        this.actorUserId = actorUserId;
        this.actorRole = actorRole;
        this.action = action;
        this.resourceType = resourceType;
        this.resourceId = resourceId;
        this.beforeData = beforeData;
        this.afterData = afterData;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.success = success;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getActorUserId() { return actorUserId; }
    public String getActorRole() { return actorRole; }
    public String getAction() { return action; }
    public String getResourceType() { return resourceType; }
    public UUID getResourceId() { return resourceId; }
    public String getBeforeData() { return beforeData; }
    public String getAfterData() { return afterData; }
    public boolean isSuccess() { return success; }
    public Instant getCreatedAt() { return createdAt; }
}
