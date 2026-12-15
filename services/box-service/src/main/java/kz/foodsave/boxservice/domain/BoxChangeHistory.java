package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "box_change_history", schema = "boxes")
public class BoxChangeHistory {

    @Id
    private UUID id;

    @Column(name = "box_id", nullable = false)
    private UUID boxId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, length = 16)
    private String field;   // PRICE, QUANTITY, STATUS

    @Column(name = "old_value", length = 64)
    private String oldValue;

    @Column(name = "new_value", length = 64)
    private String newValue;

    @Column(name = "changed_by")
    private UUID changedBy;

    @Column(length = 96)
    private String reason;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    protected BoxChangeHistory() {}

    public BoxChangeHistory(UUID boxId, UUID partnerId, String field,
                            String oldValue, String newValue, UUID changedBy) {
        this(boxId, partnerId, field, oldValue, newValue, changedBy, null);
    }

    public BoxChangeHistory(UUID boxId, UUID partnerId, String field,
                            String oldValue, String newValue, UUID changedBy, String reason) {
        this.id = UUID.randomUUID();
        this.boxId = boxId;
        this.partnerId = partnerId;
        this.field = field;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.changedBy = changedBy;
        this.reason = reason;
        this.changedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getBoxId() { return boxId; }
    public UUID getPartnerId() { return partnerId; }
    public String getField() { return field; }
    public String getOldValue() { return oldValue; }
    public String getNewValue() { return newValue; }
    public UUID getChangedBy() { return changedBy; }
    public Instant getChangedAt() { return changedAt; }
}
