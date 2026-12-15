package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Запись в partner_ledger.
 *
 * direction='C' → CREDIT (увеличивает баланс к выплате)
 * direction='D' → DEBIT  (уменьшает баланс — refund, payout, fee)
 *
 * available_at:
 *   - ORDER_CREDIT  → completed_at + 3 days (T+3 hold)
 *   - все остальные → NOW
 *
 * Идемпотентность: UNIQUE INDEX по (related_order_id, entry_type) с WHERE clause.
 */
@Entity
@Table(name = "partner_ledger", schema = "payments")
public class LedgerEntry {

    public enum Type { ORDER_CREDIT, REFUND_DEBIT, PAYOUT_DEBIT, ADJUSTMENT, FEE }
    public enum Direction { CREDIT, DEBIT }

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "entry_type", nullable = false, length = 24)
    private String entryType;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 1)
    private String direction;

    @Column(name = "related_order_id")
    private UUID relatedOrderId;

    @Column(name = "related_payment_id")
    private UUID relatedPaymentId;

    @Column(name = "related_payout_id")
    private UUID relatedPayoutId;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(length = 500)
    private String note;

    protected LedgerEntry() {}

    public LedgerEntry(UUID partnerId, Type type, Direction direction, BigDecimal amount,
                       UUID relatedOrderId, UUID relatedPaymentId, UUID relatedPayoutId,
                       Instant availableAt, String note) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.entryType = type.name();
        this.amount = amount;
        this.direction = direction == Direction.CREDIT ? "C" : "D";
        this.relatedOrderId = relatedOrderId;
        this.relatedPaymentId = relatedPaymentId;
        this.relatedPayoutId = relatedPayoutId;
        this.availableAt = availableAt;
        this.note = note;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public Type getEntryType() { return Type.valueOf(entryType); }
    public BigDecimal getAmount() { return amount; }
    public Direction getDirection() { return "C".equals(direction) ? Direction.CREDIT : Direction.DEBIT; }
    public UUID getRelatedOrderId() { return relatedOrderId; }
    public UUID getRelatedPaymentId() { return relatedPaymentId; }
    public UUID getRelatedPayoutId() { return relatedPayoutId; }
    public Instant getAvailableAt() { return availableAt; }
    public Instant getCreatedAt() { return createdAt; }
}
