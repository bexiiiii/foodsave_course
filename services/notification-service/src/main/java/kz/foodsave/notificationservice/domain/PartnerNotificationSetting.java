package kz.foodsave.notificationservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "partner_notification_settings", schema = "notifications")
@IdClass(PartnerNotificationSetting.Key.class)
public class PartnerNotificationSetting {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Id
    @Column(name = "event_type", length = 48)
    private String eventType;

    @Id
    @Column(length = 12)
    private String channel;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected PartnerNotificationSetting() {}

    public PartnerNotificationSetting(UUID partnerId, String eventType, String channel, boolean enabled) {
        this.partnerId = partnerId;
        this.eventType = eventType;
        this.channel = channel;
        this.enabled = enabled;
        this.updatedAt = Instant.now();
    }

    public void setEnabled(boolean enabled) { this.enabled = enabled; this.updatedAt = Instant.now(); }

    public UUID getPartnerId() { return partnerId; }
    public String getEventType() { return eventType; }
    public String getChannel() { return channel; }
    public boolean isEnabled() { return enabled; }
    public Instant getUpdatedAt() { return updatedAt; }

    public static class Key implements Serializable {
        private UUID partnerId;
        private String eventType;
        private String channel;

        public Key() {}
        public Key(UUID partnerId, String eventType, String channel) {
            this.partnerId = partnerId;
            this.eventType = eventType;
            this.channel = channel;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key k)) return false;
            return Objects.equals(partnerId, k.partnerId)
                    && Objects.equals(eventType, k.eventType)
                    && Objects.equals(channel, k.channel);
        }

        @Override
        public int hashCode() { return Objects.hash(partnerId, eventType, channel); }
    }
}
