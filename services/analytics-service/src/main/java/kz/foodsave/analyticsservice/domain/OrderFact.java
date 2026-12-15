package kz.foodsave.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "order_facts", schema = "analytics")
public class OrderFact {

    @Id
    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "box_id", nullable = false)
    private UUID boxId;

    @Column(name = "checkout_id", length = 64)
    private String checkoutId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "partner_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal partnerAmount;

    @Column(name = "platform_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal platformAmount;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "food_weight_grams", nullable = false)
    private long foodWeightGrams;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_dow", nullable = false)
    private short createdDow;

    @Column(name = "created_hour", nullable = false)
    private short createdHour;

    protected OrderFact() {}

    public OrderFact(UUID orderId, UUID partnerId, UUID customerId, UUID boxId,
                     int quantity, BigDecimal total, BigDecimal partner, BigDecimal platform,
                     String status, Instant createdAt, String checkoutId) {
        this.orderId = orderId;
        this.partnerId = partnerId;
        this.customerId = customerId;
        this.boxId = boxId;
        this.quantity = quantity;
        this.totalAmount = total;
        this.partnerAmount = partner;
        this.platformAmount = platform;
        this.status = status;
        this.checkoutId = checkoutId;
        this.createdAt = createdAt;
        java.time.ZonedDateTime z = createdAt.atZone(java.time.ZoneOffset.UTC);
        this.createdDow = (short) z.getDayOfWeek().getValue();
        this.createdHour = (short) z.getHour();
    }

    public short getCreatedDow() { return createdDow; }
    public short getCreatedHour() { return createdHour; }

    public void updateStatus(String status, Instant completedAt) {
        this.status = status;
        if ("COMPLETED".equals(status)) this.completedAt = completedAt;
    }

    public UUID getOrderId() { return orderId; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getCustomerId() { return customerId; }
    public String getCheckoutId() { return checkoutId; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public BigDecimal getPartnerAmount() { return partnerAmount; }
    public BigDecimal getPlatformAmount() { return platformAmount; }
    public String getStatus() { return status; }
    public long getFoodWeightGrams() { return foodWeightGrams; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
}
