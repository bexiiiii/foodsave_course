package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partners")
public class Partner {

    @Id
    private UUID id;

    @Column(name = "keycloak_user_id", nullable = false, unique = true)
    private UUID keycloakUserId;

    @Column(name = "foodsave_id", nullable = false, unique = true, length = 20)
    private String foodsaveId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(nullable = false, unique = true, length = 255)
    private String slug;

    @Column(name = "city_id", nullable = false)
    private UUID cityId;

    @Column(name = "category_id")
    private UUID categoryId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PartnerStatus status = PartnerStatus.PENDING;

    @Column(name = "commission_rate_override", precision = 5, scale = 2)
    private BigDecimal commissionRateOverride;

    @Column(length = 500)
    private String address;

    @Column(precision = 10, scale = 8)
    private BigDecimal latitude;

    @Column(precision = 11, scale = 8)
    private BigDecimal longitude;

    @Column(name = "pos_type", length = 50)
    private String posType;

    /**
     * Ключи кассы лежат в jsonb и принадлежат pos-integration-service.
     *
     * <p>Партнёр-сервис их не читает и не пишет, но без {@code updatable=false}
     * Hibernate включал колонку в каждый UPDATE как varchar — и Postgres
     * отклонял сохранение заведения целиком («column is of type jsonb but
     * expression is of type character varying»).</p>
     */
    @Column(name = "pos_credentials", columnDefinition = "jsonb",
            insertable = false, updatable = false)
    private String posCredentialsEncrypted;

    @Column(length = 5, nullable = false)
    private String locale = "ru";

    @Column(name = "is_active", nullable = false)
    private boolean active = false;

    @Column(name = "logo_url", length = 500)
    private String logoUrl;

    /** Широкое фото над карточкой заведения. */
    @Column(name = "cover_url", length = 500)
    private String coverUrl;

    /** Фото зала, витрины, фасада — листаются в карточке. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "photo_urls", columnDefinition = "jsonb", nullable = false)
    private java.util.List<String> photoUrls = new java.util.ArrayList<>();

    public String getCoverUrl() { return coverUrl; }
    public void setCoverUrl(String coverUrl) { this.coverUrl = coverUrl; touch(); }

    public java.util.List<String> getPhotoUrls() {
        return photoUrls == null ? java.util.List.of() : java.util.List.copyOf(photoUrls);
    }

    public void setPhotoUrls(java.util.List<String> urls) {
        this.photoUrls = urls == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(urls);
        touch();
    }

    /** Логин владельца, заведённого из админки: в Keycloak он есть, у нас — только для показа. */
    @Column(name = "owner_email", length = 255)
    private String ownerEmail;

    public String getOwnerEmail() { return ownerEmail; }
    public void setOwnerEmail(String ownerEmail) { this.ownerEmail = ownerEmail; touch(); }

    /** Телефон заведения для связи (не логин владельца). Заполняет администратор. */
    @Column(name = "contact_phone", length = 32)
    private String contactPhone;

    /** Почта заведения для связи (не логин владельца). */
    @Column(name = "contact_email", length = 255)
    private String contactEmail;

    /** Описание заведения, ru. */
    @Column(columnDefinition = "text")
    private String description;

    /** Основная категория еды — слаг каталога с kind=DISH; по ней панель подставляет категорию нового бокса. */
    @Column(name = "main_food_category", length = 100)
    private String mainFoodCategory;

    public String getContactPhone() { return contactPhone; }
    public void setContactPhone(String contactPhone) { this.contactPhone = contactPhone; touch(); }
    public String getContactEmail() { return contactEmail; }
    public void setContactEmail(String contactEmail) { this.contactEmail = contactEmail; touch(); }
    public String getDescription() { return description; }
    public String getMainFoodCategory() { return mainFoodCategory; }
    public void setMainFoodCategory(String mainFoodCategory) { this.mainFoodCategory = mainFoodCategory; touch(); }
    public void setDescription(String description) { this.description = description; touch(); }

    @Column(name = "rating_cached", precision = 3, scale = 2)
    private BigDecimal ratingCached;

    @Column(name = "rating_count", nullable = false)
    private int ratingCount = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Partner() {}

    public Partner(UUID keycloakUserId, String foodsaveId, String name, String slug, UUID cityId, String locale) {
        this.id = UUID.randomUUID();
        this.keycloakUserId = keycloakUserId;
        this.foodsaveId = foodsaveId;
        this.name = name;
        this.slug = slug;
        this.cityId = cityId;
        if (locale != null) this.locale = locale;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void approve() { this.status = PartnerStatus.ACTIVE; this.active = true; touch(); }
    public void reject(String reason)  { this.status = PartnerStatus.REJECTED; this.active = false; touch(); }
    public void suspend()              { this.status = PartnerStatus.SUSPENDED; this.active = false; touch(); }

    /**
     * Снять блокировку: заведение возвращается в продажу. В отличие от approve()
     * это не первое одобрение — событие PARTNER_APPROVED повторно не нужно.
     */
    public void resume() {
        this.status = PartnerStatus.ACTIVE;
        this.active = true;
        touch();
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public UUID getKeycloakUserId() { return keycloakUserId; }
    public void setKeycloakUserId(UUID keycloakUserId) { this.keycloakUserId = keycloakUserId; touch(); }
    public String getFoodsaveId() { return foodsaveId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; touch(); }
    public String getSlug() { return slug; }
    public UUID getCityId() { return cityId; }
    public void setCityId(UUID cityId) { this.cityId = cityId; touch(); }
    public UUID getCategoryId() { return categoryId; }
    public void setCategoryId(UUID categoryId) { this.categoryId = categoryId; touch(); }
    public PartnerStatus getStatus() { return status; }
    public BigDecimal getCommissionRateOverride() { return commissionRateOverride; }
    public void setCommissionRateOverride(BigDecimal r) { this.commissionRateOverride = r; touch(); }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; touch(); }
    public String getLogoUrl() { return logoUrl; }
    public void setLogoUrl(String logoUrl) { this.logoUrl = logoUrl; touch(); }
    public BigDecimal getRatingCached() { return ratingCached; }
    public void setRatingCached(BigDecimal r) { this.ratingCached = r; touch(); }
    public int getRatingCount() { return ratingCount; }
    public void setRatingCount(int c) { this.ratingCount = c; touch(); }
    public BigDecimal getLatitude() { return latitude; }
    public void setLatitude(BigDecimal latitude) { this.latitude = latitude; touch(); }
    public BigDecimal getLongitude() { return longitude; }
    public void setLongitude(BigDecimal longitude) { this.longitude = longitude; touch(); }
    public String getPosType() { return posType; }
    public void setPosType(String posType) { this.posType = posType; touch(); }
    public String getLocale() { return locale; }
    public void setLocale(String locale) { this.locale = locale; touch(); }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
