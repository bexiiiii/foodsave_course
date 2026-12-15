package kz.foodsave.reviewservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reviews", schema = "reviews")
public class Review {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false, unique = true)
    private UUID orderId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false)
    private short rating;

    @Column(columnDefinition = "text")
    private String text;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewStatus status = ReviewStatus.PUBLISHED;

    @Column(name = "moderation_note", columnDefinition = "text")
    private String moderationNote;

    @Column(name = "moderated_by")
    private UUID moderatedBy;

    @Column(name = "partner_reply", columnDefinition = "text")
    private String partnerReply;

    @Column(name = "partner_reply_at")
    private Instant partnerReplyAt;

    @Column(name = "photo_keys", columnDefinition = "text")
    private String photoKeys;   // comma-separated, ≤ 3

    /**
     * Снимки на момент отзыва: что человек купил и как его зовут. Названия
     * боксов и имена меняются, а в отзыве должно остаться то, что было.
     */
    @Column(name = "box_title", length = 255)
    private String boxTitle;

    @Column(name = "customer_name", length = 200)
    private String customerName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Review() {}

    public Review(UUID orderId, UUID customerId, UUID partnerId, int rating, String text) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.customerId = customerId;
        this.partnerId = partnerId;
        if (rating < 1 || rating > 5) throw new IllegalArgumentException("rating must be in [1,5]");
        this.rating = (short) rating;
        this.text = text;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public void moderate(ReviewStatus newStatus, String note, UUID moderator) {
        this.status = newStatus;
        this.moderationNote = note;
        this.moderatedBy = moderator;
        touch();
    }

    public void softDelete(UUID moderator) {
        moderate(ReviewStatus.DELETED, "Deleted by moderator", moderator);
    }

    public void reply(String text) {
        this.partnerReply = text;
        this.partnerReplyAt = Instant.now();
        touch();
    }

    public void setPhotoKeys(String photoKeys) { this.photoKeys = photoKeys; }
    public void setSnapshots(String boxTitle, String customerName) {
        this.boxTitle = boxTitle;
        this.customerName = customerName;
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getPartnerId() { return partnerId; }
    public int getRating() { return rating; }
    public String getText() { return text; }
    public ReviewStatus getStatus() { return status; }
    public String getModerationNote() { return moderationNote; }
    public String getPartnerReply() { return partnerReply; }
    public Instant getPartnerReplyAt() { return partnerReplyAt; }
    public String getPhotoKeys() { return photoKeys; }
    public String getBoxTitle() { return boxTitle; }
    public String getCustomerName() { return customerName; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
