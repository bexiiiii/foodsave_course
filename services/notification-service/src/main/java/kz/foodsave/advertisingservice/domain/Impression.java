package kz.foodsave.advertisingservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "impressions", schema = "advertising")
public class Impression {

    @Id
    private UUID id;

    @Column(name = "campaign_id", nullable = false)
    private UUID campaignId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(length = 64)
    private String placement;

    @Column(name = "impressed_at", nullable = false, updatable = false)
    private Instant impressedAt;

    protected Impression() {}

    public Impression(UUID campaignId, UUID userId, String placement) {
        this.id = UUID.randomUUID();
        this.campaignId = campaignId;
        this.userId = userId;
        this.placement = placement;
        this.impressedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getCampaignId() { return campaignId; }
    public UUID getUserId() { return userId; }
    public String getPlacement() { return placement; }
    public Instant getImpressedAt() { return impressedAt; }
}
