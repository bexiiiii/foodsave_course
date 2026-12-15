package kz.foodsave.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.UUID;

@Entity
@Table(name = "box_listings", schema = "analytics")
public class BoxListing {

    @Id
    @Column(name = "box_id")
    private UUID boxId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "pickup_window_start", nullable = false)
    private Instant pickupWindowStart;

    @Column(name = "pickup_window_end", nullable = false)
    private Instant pickupWindowEnd;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_dow", nullable = false)
    private short createdDow;

    @Column(name = "created_hour", nullable = false)
    private short createdHour;

    protected BoxListing() {}

    public BoxListing(UUID boxId, UUID partnerId, BigDecimal price, int quantity,
                      Instant pickupStart, Instant pickupEnd, Instant createdAt) {
        this.boxId = boxId;
        this.partnerId = partnerId;
        this.price = price;
        this.quantity = quantity;
        this.pickupWindowStart = pickupStart;
        this.pickupWindowEnd = pickupEnd;
        this.createdAt = createdAt;
        // ISO DoW: Mon=1..Sun=7. Считаем в UTC — фронт переведёт в TZ партнёра.
        ZonedDateTime z = createdAt.atZone(ZoneOffset.UTC);
        this.createdDow = (short) z.getDayOfWeek().getValue();
        this.createdHour = (short) z.getHour();
    }

    public UUID getBoxId() { return boxId; }
    public UUID getPartnerId() { return partnerId; }
    public BigDecimal getPrice() { return price; }
    public int getQuantity() { return quantity; }
    public Instant getCreatedAt() { return createdAt; }
    public short getCreatedDow() { return createdDow; }
    public short getCreatedHour() { return createdHour; }
}
