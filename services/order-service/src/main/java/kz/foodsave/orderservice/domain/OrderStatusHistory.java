package kz.foodsave.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Immutable business audit trail used for fulfilment, support and BI. */
@Entity
@Table(name = "order_status_history", schema = "orders")
public class OrderStatusHistory {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "from_status", length = 24)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 24)
    private String toStatus;

    @Column(name = "actor_type", nullable = false, length = 16)
    private String actorType;

    @Column(name = "reason_code", length = 32)
    private String reasonCode;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected OrderStatusHistory() {}

    public OrderStatusHistory(UUID orderId, OrderStatus fromStatus, OrderStatus toStatus,
                              String actorType, String reasonCode) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.fromStatus = fromStatus == null ? null : fromStatus.name();
        this.toStatus = toStatus.name();
        this.actorType = actorType;
        this.reasonCode = reasonCode;
        this.occurredAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public String getActorType() { return actorType; }
    public String getReasonCode() { return reasonCode; }
    public Instant getOccurredAt() { return occurredAt; }
}
