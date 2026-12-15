package kz.foodsave.commissionservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "commission_history", schema = "commissions")
public class CommissionHistory {

    public enum Scope { GLOBAL, PARTNER, CATEGORY }

    @Id
    private UUID id;

    @Column(nullable = false, length = 16)
    private String scope;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "category_id")
    private UUID categoryId;

    @Column(name = "old_rate", precision = 5, scale = 2)
    private BigDecimal oldRate;

    @Column(name = "new_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal newRate;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "changed_by")
    private UUID changedBy;

    protected CommissionHistory() {}

    public CommissionHistory(Scope scope, UUID partnerId, BigDecimal oldRate, BigDecimal newRate, UUID by) {
        this(scope, partnerId, null, oldRate, newRate, by);
    }

    public CommissionHistory(Scope scope, UUID partnerId, UUID categoryId,
                             BigDecimal oldRate, BigDecimal newRate, UUID by) {
        this.id = UUID.randomUUID();
        this.scope = scope.name();
        this.partnerId = partnerId;
        this.categoryId = categoryId;
        this.oldRate = oldRate;
        this.newRate = newRate;
        this.changedAt = Instant.now();
        this.changedBy = by;
    }

    public UUID getId() { return id; }
    public String getScope() { return scope; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getCategoryId() { return categoryId; }
    public BigDecimal getOldRate() { return oldRate; }
    public BigDecimal getNewRate() { return newRate; }
    public Instant getChangedAt() { return changedAt; }
    public UUID getChangedBy() { return changedBy; }
}
