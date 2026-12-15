package kz.foodsave.userservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class UserAccount {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "keycloak_id", nullable = false, unique = true)
    private UUID keycloakId;

    @Column(name = "foodsave_id", nullable = false, unique = true, length = 20)
    private String foodsaveId;

    @Column(length = 32)
    private String phone;

    /** false — номер вписан покупателем без SMS: для связи по заказу, не для входа. */
    @Column(name = "phone_verified", nullable = false)
    private boolean phoneVerified = true;

    @Column(length = 255)
    private String email;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    @Column(name = "avatar_url", length = 500)
    private String avatarUrl;

    /**
     * Stable Telegram subject supplied by the trusted identity provider. It is
     * deliberately kept in the user domain, never in product analytics.
     */
    @Column(name = "telegram_user_id", length = 32, unique = true)
    private String telegramUserId;

    @Column(length = 5, nullable = false)
    private String locale = "ru";

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserAccount() {}

    public UserAccount(UUID keycloakId, String foodsaveId, String phone, String email, String locale) {
        this.id = UUID.randomUUID();
        this.keycloakId = keycloakId;
        this.foodsaveId = foodsaveId;
        this.phone = phone;
        this.email = email;
        if (locale != null) this.locale = locale;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public void softDelete() {
        // Заблокированный мог бы снять блокировку связкой «удалить → войти снова».
        if (deletedAt == null) this.deletedWhileBlocked = !active;
        this.active = false;
        this.deletedAt = Instant.now();
        touch();
    }

    /** Была ли запись заблокирована в момент удаления: возврат аккаунта блокировку не снимает. */
    @Column(name = "deleted_while_blocked", nullable = false)
    private boolean deletedWhileBlocked = false;

    /** Сколько после удаления аккаунт можно вернуть входом. */
    public static final java.time.Duration DELETE_GRACE = java.time.Duration.ofDays(30);

    /** Пищевые предпочтения: vegan, vegetarian, halal, lactose_free, gluten_free. */
    @jakarta.persistence.Column(name = "dietary_preferences", columnDefinition = "text[]")
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.ARRAY)
    private String[] dietaryPreferences = new String[0];

    /** Любимые категории каталога — слаги из partners.categories. */
    @jakarta.persistence.Column(name = "favorite_categories", columnDefinition = "text[]")
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.ARRAY)
    private String[] favoriteCategories = new String[0];

    /** Радиус поиска в метрах; null — без ограничения. */
    @jakarta.persistence.Column(name = "max_distance_meters")
    private Integer maxDistanceMeters;

    public String[] getDietaryPreferences() {
        return dietaryPreferences == null ? new String[0] : dietaryPreferences;
    }

    public void setDietaryPreferences(String[] values) {
        this.dietaryPreferences = values == null ? new String[0] : values;
    }

    public String[] getFavoriteCategories() {
        return favoriteCategories == null ? new String[0] : favoriteCategories;
    }

    public void setFavoriteCategories(String[] values) {
        this.favoriteCategories = values == null ? new String[0] : values;
    }

    public Integer getMaxDistanceMeters() { return maxDistanceMeters; }

    public void setMaxDistanceMeters(Integer value) { this.maxDistanceMeters = value; }

    /** Последняя известная геопозиция — её присылает приложение. */
    @jakarta.persistence.Column(name = "last_latitude", precision = 10, scale = 8)
    private java.math.BigDecimal lastLatitude;

    @jakarta.persistence.Column(name = "last_longitude", precision = 11, scale = 8)
    private java.math.BigDecimal lastLongitude;

    @jakarta.persistence.Column(name = "last_address", length = 500)
    private String lastAddress;

    @jakarta.persistence.Column(name = "last_city_id")
    private UUID lastCityId;

    @jakarta.persistence.Column(name = "location_updated_at")
    private java.time.Instant locationUpdatedAt;

    public java.math.BigDecimal getLastLatitude() { return lastLatitude; }
    public java.math.BigDecimal getLastLongitude() { return lastLongitude; }
    public String getLastAddress() { return lastAddress; }
    public UUID getLastCityId() { return lastCityId; }
    public java.time.Instant getLocationUpdatedAt() { return locationUpdatedAt; }

    public void updateLocation(java.math.BigDecimal lat, java.math.BigDecimal lng,
                               String address, UUID cityId) {
        this.lastLatitude = lat;
        this.lastLongitude = lng;
        this.lastAddress = address;
        this.lastCityId = cityId;
        this.locationUpdatedAt = java.time.Instant.now();
    }

    /** Город, вычисленный сервером по координатам; время точки не трогаем. */
    public void assignCity(UUID cityId) {
        this.lastCityId = cityId;
    }

    /**
     * FoodSave Trust Score: 0–100, начинается с 80. Снаружи показываем не
     * число, а статус — 🟢 Reliable / 🟡 Attention / 🟠 Risk / 🔴 Restricted.
     */
    @Column(name = "trust_score", nullable = false)
    private int trustScore = 80;

    /** Пока не null и в будущем — новых броней делать нельзя (временное ограничение). */
    @Column(name = "restricted_until")
    private Instant restrictedUntil;

    public int getTrustScore() { return trustScore; }

    public void adjustTrust(int delta) {
        this.trustScore = Math.max(0, Math.min(100, trustScore + delta));
        touch();
    }

    public Instant getRestrictedUntil() { return restrictedUntil; }
    public void restrictUntil(Instant until) { this.restrictedUntil = until; touch(); }

    public TrustBand trustBand() {
        if (isBlocked()) return TrustBand.RESTRICTED;
        if (restrictedUntil != null && restrictedUntil.isAfter(Instant.now())) return TrustBand.RESTRICTED;
        if (trustScore >= 80) return TrustBand.RELIABLE;
        if (trustScore >= 60) return TrustBand.ATTENTION;
        if (trustScore >= 40) return TrustBand.RISK;
        return TrustBand.RESTRICTED;
    }

    /**
     * Заблокирован администратором бессрочно: учётная запись выключена, но не
     * удалена. Удалённые по GDPR тоже неактивны, их блокировкой не считаем —
     * иначе сломали бы им прежнее поведение.
     */
    public boolean isBlocked() { return !active && deletedAt == null; }

    /** Временная блокировка не отличается от ограничения trust score: брони закрыты до {@code until}. */
    public void blockUntil(Instant until) {
        this.restrictedUntil = until;
        touch();
    }

    /**
     * Человек вернулся в течение 30 дней после удаления: запись снова действует.
     * Позже срока не восстанавливаем; блокировка, стоявшая до удаления, остаётся.
     *
     * @return {@code true}, если запись восстановлена
     */
    public boolean restore() {
        if (deletedAt == null || deletedAt.plus(DELETE_GRACE).isBefore(Instant.now())) return false;
        this.deletedAt = null;
        this.active = !deletedWhileBlocked;
        this.deletedWhileBlocked = false;
        touch();
        return true;
    }

    /** Бессрочная блокировка: выключаем запись, ограничение по сроку не трогаем. */
    public void block() {
        this.active = false;
        touch();
    }

    /** Снять блокировку и любое ограничение броней. Удалённую запись не воскрешаем. */
    public void unblock() {
        if (deletedAt == null) this.active = true;
        this.restrictedUntil = null;
        touch();
    }

    public Instant getDeletedAt() { return deletedAt; }

    /** Хоть раз покупал — локальный флаг для Day-0-триггера, без похода в order-service. */
    @Column(name = "has_ordered", nullable = false)
    private boolean hasOrdered = false;

    public boolean isHasOrdered() { return hasOrdered; }
    public void markHasOrdered() { this.hasOrdered = true; touch(); }

    public UUID getId() { return id; }
    public UUID getKeycloakId() { return keycloakId; }
    public String getFoodsaveId() { return foodsaveId; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; touch(); }
    public boolean isPhoneVerified() { return phoneVerified; }
    public void setPhoneVerified(boolean verified) { this.phoneVerified = verified; touch(); }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; touch(); }
    public String getFirstName() { return firstName; }
    public void setFirstName(String firstName) { this.firstName = firstName; touch(); }
    public String getLastName() { return lastName; }
    public void setLastName(String lastName) { this.lastName = lastName; touch(); }
    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; touch(); }
    public String getTelegramUserId() { return telegramUserId; }
    public void setTelegramUserId(String telegramUserId) { this.telegramUserId = telegramUserId; touch(); }
    public String getLocale() { return locale; }
    public void setLocale(String locale) { this.locale = locale; touch(); }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
