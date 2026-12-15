package kz.foodsave.reviewservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "foodsave_find_video_votes", schema = "reviews")
public class FoodSaveFindVideoVote {
    @Id private UUID id = UUID.randomUUID();
    @Column(name = "video_id", nullable = false) private UUID videoId;
    @Column(name = "customer_id", nullable = false) private UUID customerId;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    protected FoodSaveFindVideoVote() {}
    public FoodSaveFindVideoVote(UUID videoId, UUID customerId) { this.videoId = videoId; this.customerId = customerId; }
}
