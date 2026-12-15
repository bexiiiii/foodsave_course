package kz.foodsave.notificationservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Выключатель типа уведомления на всю платформу. Нет строки — включено. */
@Entity
@Table(name = "platform_notification_settings", schema = "notifications")
public class PlatformNotificationSetting {

    @Id
    @Column(length = 64)
    private String type;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    /** «HH:mm» по Алматы — только у типов по расписанию (подборка в пик); null — время из конфига. */
    @Column(name = "send_time", length = 5)
    private String sendTime;

    protected PlatformNotificationSetting() {}

    public PlatformNotificationSetting(String type, boolean enabled, UUID updatedBy) {
        this.type = type;
        this.enabled = enabled;
        this.updatedBy = updatedBy;
        this.updatedAt = Instant.now();
    }

    public void set(boolean enabled, UUID by) {
        this.enabled = enabled;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public void setSendTime(String sendTime, UUID by) {
        this.sendTime = sendTime;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public String getType() { return type; }
    public String getSendTime() { return sendTime; }
    public boolean isEnabled() { return enabled; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedBy() { return updatedBy; }
}
