package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "manual_adjustments", schema = "payments")
public class ManualAdjustment {

    @Id
    private UUID id;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 1)
    private String direction;   // C / D

    @Column(nullable = false, columnDefinition = "text")
    private String reason;

    @Column(name = "ledger_entry_id")
    private UUID ledgerEntryId;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ManualAdjustment() {}

    public ManualAdjustment(UUID partnerId, UUID orderId, BigDecimal amount, String direction,
                            String reason, UUID ledgerEntryId, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.orderId = orderId;
        this.amount = amount;
        this.direction = direction;
        this.reason = reason;
        this.ledgerEntryId = ledgerEntryId;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public BigDecimal getAmount() { return amount; }
    public String getDirection() { return direction; }
    public String getReason() { return reason; }
    public Instant getCreatedAt() { return createdAt; }
}
