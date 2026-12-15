package kz.foodsave.userservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_tags", schema = "users")
public class UserTag {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 48)
    private String tag;

    @Column(name = "tag_type", nullable = false, length = 8)
    private String tagType = "MANUAL";

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected UserTag() {}

    public UserTag(UUID userId, String tag, String tagType, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.tag = tag;
        this.tagType = tagType == null ? "MANUAL" : tagType;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getTag() { return tag; }
    public String getTagType() { return tagType; }
    public Instant getCreatedAt() { return createdAt; }
}
