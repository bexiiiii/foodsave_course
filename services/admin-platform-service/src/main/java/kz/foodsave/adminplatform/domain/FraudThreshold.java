package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "fraud_thresholds", schema = "admin_platform")
public class FraudThreshold {

    @Id
    private UUID id;

    @Column(name = "rule_key", nullable = false, length = 48, unique = true)
    private String ruleKey;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal threshold;

    @Column(name = "window_days", nullable = false)
    private int windowDays = 7;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected FraudThreshold() {}

    public FraudThreshold(String ruleKey, BigDecimal threshold, int windowDays, UUID updatedBy) {
        this.id = UUID.randomUUID();
        this.ruleKey = ruleKey;
        this.threshold = threshold;
        this.windowDays = windowDays;
        this.updatedBy = updatedBy;
        this.updatedAt = Instant.now();
    }

    public void update(BigDecimal threshold, int windowDays, boolean enabled, UUID updatedBy) {
        this.threshold = threshold;
        this.windowDays = windowDays;
        this.enabled = enabled;
        this.updatedBy = updatedBy;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getRuleKey() { return ruleKey; }
    public BigDecimal getThreshold() { return threshold; }
    public int getWindowDays() { return windowDays; }
    public boolean isEnabled() { return enabled; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
}
