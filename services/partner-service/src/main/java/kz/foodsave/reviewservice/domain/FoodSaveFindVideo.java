package kz.foodsave.reviewservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A customer clip from a completed pickup. Never public before moderation. */
@Entity
@Table(name = "foodsave_find_videos", schema = "reviews")
public class FoodSaveFindVideo {
    @Id private UUID id;
    @Column(name = "order_id", nullable = false, unique = true) private UUID orderId;
    @Column(name = "customer_id", nullable = false) private UUID customerId;
    @Column(name = "partner_id", nullable = false) private UUID partnerId;
    @Column(name = "video_file_id", unique = true) private UUID videoFileId;
    @Column(name = "external_url", length = 2048) private String externalUrl;
    @Column(length = 500) private String caption;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    private FindVideoStatus status = FindVideoStatus.PENDING;
    @Column(name = "moderation_note", columnDefinition = "text") private String moderationNote;
    @Column(name = "moderated_by") private UUID moderatedBy;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt = Instant.now();
    @Column(name = "published_at") private Instant publishedAt;

    protected FoodSaveFindVideo() {}
    public FoodSaveFindVideo(UUID orderId, UUID customerId, UUID partnerId, UUID videoFileId,
                             String externalUrl, String caption) {
        this.id = UUID.randomUUID(); this.orderId = orderId; this.customerId = customerId;
        this.partnerId = partnerId; this.videoFileId = videoFileId;
        this.externalUrl = externalUrl; this.caption = caption;
    }
    public void moderate(FindVideoStatus newStatus, String note, UUID moderator) {
        this.status = newStatus; this.moderationNote = note; this.moderatedBy = moderator;
        this.publishedAt = newStatus == FindVideoStatus.PUBLISHED ? Instant.now() : null;
    }
    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getVideoFileId() { return videoFileId; }
    public String getExternalUrl() { return externalUrl; }
    public String getCaption() { return caption; }
    public FindVideoStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
}
