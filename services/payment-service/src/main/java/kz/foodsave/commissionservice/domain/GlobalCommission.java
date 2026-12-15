package kz.foodsave.commissionservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "global_commission", schema = "commissions")
public class GlobalCommission {

    @Id
    private Short id = 1;

    @Column(name = "rate_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal ratePercent;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected GlobalCommission() {}

    public GlobalCommission(BigDecimal ratePercent) {
        this.id = 1;
        this.ratePercent = ratePercent;
        this.updatedAt = Instant.now();
    }

    public void update(BigDecimal newRate, UUID by) {
        this.ratePercent = newRate;
        this.updatedAt = Instant.now();
        this.updatedBy = by;
    }

    public Short getId() { return id; }
    public BigDecimal getRatePercent() { return ratePercent; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedBy() { return updatedBy; }
}
