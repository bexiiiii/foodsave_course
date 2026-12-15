package kz.foodsave.advertisingservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "story_views", schema = "advertising")
public class StoryView {

    public enum EventType { VIEW, CLICK }

    @Id
    private UUID id;

    @Column(name = "story_id", nullable = false)
    private UUID storyId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "event_type", nullable = false, length = 16)
    private String eventType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StoryView() {}

    public StoryView(UUID storyId, UUID userId, EventType eventType) {
        this.id = UUID.randomUUID();
        this.storyId = storyId;
        this.userId = userId;
        this.eventType = eventType.name();
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
}
