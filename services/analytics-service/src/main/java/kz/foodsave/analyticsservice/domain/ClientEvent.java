package kz.foodsave.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.UUID;

@Entity
@Table(name = "client_events", schema = "analytics")
public class ClientEvent {

    @Id
    private UUID id;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "session_id", length = 64)
    private String sessionId;

    @Column(name = "anonymous_id", length = 64)
    private String anonymousId;

    @Column(length = 16)
    private String platform;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Column(name = "schema_version")
    private Short schemaVersion;

    @Column(name = "source_surface", length = 64)
    private String sourceSurface;

    @Column(name = "campaign_id", length = 96)
    private String campaignId;

    @Column(name = "checkout_id", length = 64)
    private String checkoutId;

    @Column(name = "notification_id", length = 64)
    private String notificationId;

    @Column(name = "experiment_id", length = 96)
    private String experimentId;

    @Column(name = "experiment_variant", length = 32)
    private String experimentVariant;

    @Column(name = "properties_json", columnDefinition = "TEXT")
    private String propertiesJson;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    @Column(name = "object_type", length = 32)
    private String objectType;

    @Column(name = "object_id")
    private UUID objectId;

    @Column(length = 48)
    private String source;

    @Column(length = 255)
    private String utm;

    @Column(name = "city_id")
    private UUID cityId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "event_dow", nullable = false)
    private short eventDow;

    @Column(name = "event_hour", nullable = false)
    private short eventHour;

    protected ClientEvent() {}

    public ClientEvent(UUID id, UUID userId, String sessionId, String anonymousId,
                       String platform, String appVersion, Short schemaVersion,
                       String sourceSurface, String campaignId, String checkoutId,
                       String notificationId, String experimentId, String experimentVariant,
                       String propertiesJson, String eventType, String objectType,
                       UUID objectId, String source, String utm, UUID cityId, Instant occurredAt) {
        this.id = id == null ? UUID.randomUUID() : id;
        this.userId = userId;
        this.sessionId = sessionId;
        this.anonymousId = anonymousId;
        this.platform = platform;
        this.appVersion = appVersion;
        this.schemaVersion = schemaVersion;
        this.sourceSurface = sourceSurface;
        this.campaignId = campaignId;
        this.checkoutId = checkoutId;
        this.notificationId = notificationId;
        this.experimentId = experimentId;
        this.experimentVariant = experimentVariant;
        this.propertiesJson = propertiesJson;
        this.eventType = eventType;
        this.objectType = objectType;
        this.objectId = objectId;
        this.source = source;
        this.utm = utm;
        this.cityId = cityId;
        this.occurredAt = occurredAt == null ? Instant.now() : occurredAt;
        ZonedDateTime z = this.occurredAt.atZone(ZoneOffset.UTC);
        this.eventDow = (short) z.getDayOfWeek().getValue();
        this.eventHour = (short) z.getHour();
    }

    public UUID getId() { return id; }
    public String getEventType() { return eventType; }
    public Instant getOccurredAt() { return occurredAt; }
}
