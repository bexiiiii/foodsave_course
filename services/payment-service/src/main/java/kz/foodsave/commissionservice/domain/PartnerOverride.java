package kz.foodsave.commissionservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_overrides", schema = "commissions")
public class PartnerOverride {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "rate_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal ratePercent;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected PartnerOverride() {}

    public PartnerOverride(UUID partnerId, BigDecimal rate, UUID by) {
        this.partnerId = partnerId;
        this.ratePercent = rate;
        this.updatedAt = Instant.now();
        this.updatedBy = by;
    }

    public void update(BigDecimal rate, UUID by) {
        this.ratePercent = rate;
        this.updatedAt = Instant.now();
        this.updatedBy = by;
    }

    public UUID getPartnerId() { return partnerId; }
    public BigDecimal getRatePercent() { return ratePercent; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedBy() { return updatedBy; }
}
