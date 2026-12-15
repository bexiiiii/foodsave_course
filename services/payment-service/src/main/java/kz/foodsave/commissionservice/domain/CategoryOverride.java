package kz.foodsave.commissionservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Ставка комиссии по категории заведения (screen 91). */
@Entity
@Table(name = "category_overrides", schema = "commissions")
public class CategoryOverride {

    @Id
    @Column(name = "category_id")
    private UUID categoryId;

    @Column(name = "rate_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal ratePercent;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected CategoryOverride() {}

    public CategoryOverride(UUID categoryId, BigDecimal rate, UUID by) {
        this.categoryId = categoryId;
        this.ratePercent = rate;
        this.updatedAt = Instant.now();
        this.updatedBy = by;
    }

    public void update(BigDecimal rate, UUID by) {
        this.ratePercent = rate;
        this.updatedAt = Instant.now();
        this.updatedBy = by;
    }

    public UUID getCategoryId() { return categoryId; }
    public BigDecimal getRatePercent() { return ratePercent; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedBy() { return updatedBy; }
}
