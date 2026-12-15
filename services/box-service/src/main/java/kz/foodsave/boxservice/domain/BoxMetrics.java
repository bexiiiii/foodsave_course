package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "box_metrics", schema = "boxes")
public class BoxMetrics {

    @Id
    @Column(name = "box_id")
    private UUID boxId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false)
    private long views = 0;

    @Column(nullable = false)
    private long clicks = 0;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected BoxMetrics() {}

    public BoxMetrics(UUID boxId, UUID partnerId) {
        this.boxId = boxId;
        this.partnerId = partnerId;
        this.views = 0;
        this.clicks = 0;
        this.updatedAt = Instant.now();
    }

    public void addView() { this.views++; this.updatedAt = Instant.now(); }
    public void addClick() { this.clicks++; this.updatedAt = Instant.now(); }

    public UUID getBoxId() { return boxId; }
    public UUID getPartnerId() { return partnerId; }
    public long getViews() { return views; }
    public long getClicks() { return clicks; }
    public Instant getUpdatedAt() { return updatedAt; }
}
