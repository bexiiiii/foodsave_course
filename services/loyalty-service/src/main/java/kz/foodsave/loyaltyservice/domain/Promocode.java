package kz.foodsave.loyaltyservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "promocodes", schema = "loyalty")
public class Promocode {

    public enum Type { PERCENTAGE, FIXED, FREE_BOX }

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Type type;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal value;

    @Column(name = "min_order_amount", precision = 12, scale = 2)
    private BigDecimal minOrderAmount;

    @Column(name = "max_uses")
    private Integer maxUses;

    @Column(name = "uses_count", nullable = false)
    private int usesCount = 0;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_to")
    private Instant validTo;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by")
    private UUID createdBy;

    protected Promocode() {}

    public Promocode(String code, Type type, BigDecimal value, Instant validFrom,
                     Instant validTo, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.type = type;
        this.value = value;
        this.validFrom = validFrom == null ? Instant.now() : validFrom;
        this.validTo = validTo;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public boolean isUsableNow() {
        Instant now = Instant.now();
        if (!active) return false;
        if (validFrom.isAfter(now)) return false;
        if (validTo != null && validTo.isBefore(now)) return false;
        return maxUses == null || usesCount < maxUses;
    }

    public void incrementUses() { this.usesCount += 1; }
    public void setActive(boolean active) { this.active = active; }
    public void setMinOrderAmount(BigDecimal minOrderAmount) { this.minOrderAmount = minOrderAmount; }
    public void setMaxUses(Integer maxUses) { this.maxUses = maxUses; }
    public void setPartnerId(UUID partnerId) { this.partnerId = partnerId; }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public Type getType() { return type; }
    public BigDecimal getValue() { return value; }
    public BigDecimal getMinOrderAmount() { return minOrderAmount; }
    public Integer getMaxUses() { return maxUses; }
    public int getUsesCount() { return usesCount; }
    public Instant getValidFrom() { return validFrom; }
    public Instant getValidTo() { return validTo; }
    public UUID getPartnerId() { return partnerId; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
