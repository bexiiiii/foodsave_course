package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Событие платформы, которое видел движок автоматизаций (неявка, отмена, отзыв, обращение…). */
@Entity
@Table(name = "automation_facts", schema = "admin_platform")
public class AutomationFact {

    @Id
    private UUID id;

    @Column(nullable = false, length = 48)
    private String kind;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "customer_id")
    private UUID customerId;

    @Column(name = "object_id")
    private UUID objectId;

    /** Факты события JSON-объектом — для проверки правила на истории. */
    @Column(columnDefinition = "text")
    private String data;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected AutomationFact() {}

    public AutomationFact(String kind, UUID partnerId, UUID customerId, UUID objectId, String data, Instant occurredAt) {
        this.id = UUID.randomUUID();
        this.kind = kind;
        this.partnerId = partnerId;
        this.customerId = customerId;
        this.objectId = objectId;
        this.data = data;
        this.occurredAt = occurredAt == null ? Instant.now() : occurredAt;
    }

    public UUID getId() { return id; }
    public String getKind() { return kind; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getObjectId() { return objectId; }
    public String getData() { return data; }
    public Instant getOccurredAt() { return occurredAt; }
}
