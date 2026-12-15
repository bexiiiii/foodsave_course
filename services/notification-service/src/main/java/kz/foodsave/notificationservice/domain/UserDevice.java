package kz.foodsave.notificationservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_devices", schema = "notifications")
public class UserDevice {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "fcm_token", nullable = false, length = 500)
    private String fcmToken;

    @Column(nullable = false, length = 5)
    private String locale = "ru";

    @Column(nullable = false, length = 16)
    private String platform;

    @Column(name = "app_context", nullable = false, length = 16)
    private String appContext = "CUSTOMER";    // CUSTOMER | PARTNER_PRO | ADMIN

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Первая регистрация токена — для аналитики установок. */
    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    /** Последнее открытие приложения (регистрация токена при запуске). */
    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "deactivated_at")
    private Instant deactivatedAt;

    /** {@link DeactivationReason} — строкой, чтобы старые значения не ломали чтение. */
    @Column(name = "deactivation_reason", length = 24)
    private String deactivationReason;

    @Column(name = "install_id", length = 128)
    private String installId;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Column(name = "os_version", length = 32)
    private String osVersion;

    @Column(name = "last_validated_at")
    private Instant lastValidatedAt;

    /** Почему токен погас. */
    public enum DeactivationReason {
        /** FCM: UNREGISTERED / NotRegistered / InvalidRegistration — приложение удалено. */
        UNINSTALLED,
        /** Тот же человек и платформа прислали новый токен: ротация или переустановка. */
        REPLACED,
        /** Выход из аккаунта или телефон перешёл к другому аккаунту. */
        LOGGED_OUT,
        /** Приложение очень давно не открывали — токен считаем протухшим. */
        EXPIRED_INACTIVE,
        /** Погас до того, как причину стали записывать. */
        UNKNOWN
    }

    protected UserDevice() {}

    public UserDevice(UUID userId, String fcmToken, String locale, String platform) {
        this(userId, fcmToken, locale, platform, "CUSTOMER");
    }

    public UserDevice(UUID userId, String fcmToken, String locale, String platform, String appContext) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.fcmToken = fcmToken;
        if (locale != null) this.locale = locale;
        this.platform = platform;
        if (appContext != null) this.appContext = appContext;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
        this.firstSeenAt = this.createdAt;
        this.lastSeenAt = this.createdAt;
    }

    public void touch() { this.updatedAt = Instant.now(); }
    public void deactivate() { deactivate(DeactivationReason.UNKNOWN); }
    public void deactivate(DeactivationReason reason) {
        this.active = false;
        touch();
        this.deactivatedAt = this.updatedAt;
        this.deactivationReason = reason == null ? DeactivationReason.UNKNOWN.name() : reason.name();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getFcmToken() { return fcmToken; }
    public String getLocale() { return locale; }
    public String getPlatform() { return platform; }
    public String getAppContext() { return appContext; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getFirstSeenAt() { return firstSeenAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getDeactivatedAt() { return deactivatedAt; }
    public String getDeactivationReason() { return deactivationReason; }
    public String getInstallId() { return installId; }
    public String getAppVersion() { return appVersion; }
    public String getOsVersion() { return osVersion; }
    public Instant getLastValidatedAt() { return lastValidatedAt; }
}
