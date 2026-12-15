package kz.foodsave.userservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

@Entity
@Table(name = "notification_preferences", schema = "users")
public class NotificationPreferences {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "push_enabled", nullable = false)
    private boolean pushEnabled = true;

    @Column(name = "sms_enabled", nullable = false)
    private boolean smsEnabled = true;

    @Column(name = "email_enabled", nullable = false)
    private boolean emailEnabled = true;

    @Column(name = "geo_push_enabled", nullable = false)
    private boolean geoPushEnabled = true;

    @Column(name = "marketing_enabled", nullable = false)
    private boolean marketingEnabled = false;

    /** «Избранное»: любимое заведение выставило боксы. */
    @Column(name = "favorites_push_enabled", nullable = false)
    private boolean favoritesPushEnabled = true;

    /** «Акции»: возврат, напоминания о корзине и повторе заказа, рассылки. */
    @Column(name = "promo_push_enabled", nullable = false)
    private boolean promoPushEnabled = true;

    @Column(name = "quiet_hours_start")
    private LocalTime quietHoursStart;

    @Column(name = "quiet_hours_end")
    private LocalTime quietHoursEnd;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected NotificationPreferences() {}

    public NotificationPreferences(UUID userId) {
        this.userId = userId;
        this.updatedAt = Instant.now();
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public UUID getUserId() { return userId; }
    public boolean isPushEnabled() { return pushEnabled; }
    public void setPushEnabled(boolean v) { this.pushEnabled = v; touch(); }
    public boolean isSmsEnabled() { return smsEnabled; }
    public void setSmsEnabled(boolean v) { this.smsEnabled = v; touch(); }
    public boolean isEmailEnabled() { return emailEnabled; }
    public void setEmailEnabled(boolean v) { this.emailEnabled = v; touch(); }
    public boolean isGeoPushEnabled() { return geoPushEnabled; }
    public void setGeoPushEnabled(boolean v) { this.geoPushEnabled = v; touch(); }
    public boolean isMarketingEnabled() { return marketingEnabled; }
    public void setMarketingEnabled(boolean v) { this.marketingEnabled = v; touch(); }
    public boolean isFavoritesPushEnabled() { return favoritesPushEnabled; }
    public void setFavoritesPushEnabled(boolean v) { this.favoritesPushEnabled = v; touch(); }
    public boolean isPromoPushEnabled() { return promoPushEnabled; }
    public void setPromoPushEnabled(boolean v) { this.promoPushEnabled = v; touch(); }

    /**
     * Старый единый выключатель «реклама» из выпущенных сборок приложения:
     * включает и выключает «Избранное» и «Акции» вместе.
     */
    public void setLegacyMarketing(boolean v) {
        // Выпущенное приложение при любом сохранении присылает весь объект настроек и
        // возвращает marketing таким, каким получило. Значение без изменений — не команда:
        // иначе оно включило бы обратно тип, который человек выключил по отдельности.
        if (v == legacyMarketing()) return;
        this.marketingEnabled = v;
        this.favoritesPushEnabled = v;
        this.promoPushEnabled = v;
        touch();
    }

    /** Что показать старому выключателю: включён, пока включён хотя бы один тип. */
    public boolean legacyMarketing() { return favoritesPushEnabled || promoPushEnabled; }

    /** Какие маркетинговые пуши сейчас дойдут: FAVORITES / NEARBY / PROMO. Пуши выключены — никакие. */
    public java.util.Set<String> activeMarketingTypes() {
        java.util.Set<String> out = new java.util.TreeSet<>();
        if (!pushEnabled) return out;
        if (favoritesPushEnabled) out.add("FAVORITES");
        if (geoPushEnabled) out.add("NEARBY");
        if (promoPushEnabled) out.add("PROMO");
        return out;
    }

    public LocalTime getQuietHoursStart() { return quietHoursStart; }
    public void setQuietHoursStart(LocalTime v) { this.quietHoursStart = v; touch(); }
    public LocalTime getQuietHoursEnd() { return quietHoursEnd; }
    public void setQuietHoursEnd(LocalTime v) { this.quietHoursEnd = v; touch(); }
    public Instant getUpdatedAt() { return updatedAt; }
}
