package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "box_reservations", schema = "boxes")
public class BoxReservation {

    public enum Status { ACTIVE, RELEASED, CONSUMED }

    @Id
    private UUID id;

    @Column(name = "box_id", nullable = false)
    private UUID boxId;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.ACTIVE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    protected BoxReservation() {}

    public BoxReservation(UUID boxId, UUID orderId, int quantity) {
        this.id = UUID.randomUUID();
        this.boxId = boxId;
        this.orderId = orderId;
        this.quantity = quantity;
        this.createdAt = Instant.now();
    }

    public void release() {
        this.status = Status.RELEASED;
        this.releasedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getBoxId() { return boxId; }
    public UUID getOrderId() { return orderId; }
    public int getQuantity() { return quantity; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
