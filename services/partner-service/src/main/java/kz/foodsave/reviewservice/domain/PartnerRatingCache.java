package kz.foodsave.reviewservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_rating_cache", schema = "reviews")
public class PartnerRatingCache {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "avg_rating", nullable = false, precision = 3, scale = 2)
    private BigDecimal avgRating = BigDecimal.ZERO;

    @Column(name = "review_count", nullable = false)
    private int reviewCount;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PartnerRatingCache() {}

    public PartnerRatingCache(UUID partnerId) {
        this.partnerId = partnerId;
        this.updatedAt = Instant.now();
    }

    public void update(BigDecimal avg, int count) {
        this.avgRating = avg == null ? BigDecimal.ZERO : avg;
        this.reviewCount = count;
        this.updatedAt = Instant.now();
    }

    public UUID getPartnerId() { return partnerId; }
    public BigDecimal getAvgRating() { return avgRating; }
    public int getReviewCount() { return reviewCount; }
    public Instant getUpdatedAt() { return updatedAt; }
}
