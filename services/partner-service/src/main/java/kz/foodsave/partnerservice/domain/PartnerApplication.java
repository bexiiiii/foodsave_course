package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Заявка на подключение заведения с публичной формы. Хранит всё для карточки
 * заведения; пароль владельца — только в Keycloak (аккаунт выключен до решения).
 */
@Entity
@Table(name = "partner_applications", schema = "partners")
public class PartnerApplication {

    public enum Status { NEW, CONTACTED, APPROVED, REJECTED }

    @Id
    private UUID id;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(name = "category_slug", length = 100)
    private String categorySlug;

    @Column(name = "city_id", nullable = false)
    private UUID cityId;

    @Column(name = "city_name", length = 120)
    private String cityName;

    @Column(nullable = false, length = 500)
    private String address;

    @Column(nullable = false, precision = 10, scale = 8)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 11, scale = 8)
    private BigDecimal longitude;

    @Column(name = "opening_time")
    private LocalTime openingTime;

    @Column(name = "closing_time")
    private LocalTime closingTime;

    @Column(name = "owner_first_name", nullable = false, length = 100)
    private String ownerFirstName;

    @Column(name = "owner_last_name", length = 100)
    private String ownerLastName;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(nullable = false, length = 20)
    private String phone;

    @Column(length = 1000)
    private String comment;

    @Column(length = 5)
    private String locale;

    @Column(name = "owner_keycloak_user_id")
    private UUID ownerKeycloakUserId;

    @Column(nullable = false, length = 16)
    private String status = Status.NEW.name();

    @Column(name = "reject_reason", length = 500)
    private String rejectReason;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(length = 32)
    private String source;

    @Column(name = "client_ip", length = 64)
    private String clientIp;

    @Column(name = "status_changed_by")
    private UUID statusChangedBy;

    @Column(name = "status_changed_at")
    private Instant statusChangedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Кухни, график по дням, юрлицо — необязательное, см. {@link PartnerApplicationDetails}. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "details", columnDefinition = "jsonb")
    private PartnerApplicationDetails details;

    protected PartnerApplication() {}

    public PartnerApplication(UUID id, String name, String categorySlug, UUID cityId, String cityName,
                              String address, BigDecimal latitude, BigDecimal longitude,
                              LocalTime openingTime, LocalTime closingTime,
                              String ownerFirstName, String ownerLastName, String email, String phone,
                              String comment, String locale, String source, String clientIp) {
        this.id = id;
        this.name = name;
        this.categorySlug = categorySlug;
        this.cityId = cityId;
        this.cityName = cityName;
        this.address = address;
        this.latitude = latitude;
        this.longitude = longitude;
        this.openingTime = openingTime;
        this.closingTime = closingTime;
        this.ownerFirstName = ownerFirstName;
        this.ownerLastName = ownerLastName;
        this.email = email;
        this.phone = phone;
        this.comment = comment;
        this.locale = locale;
        this.source = source;
        this.clientIp = clientIp;
        this.createdAt = Instant.now();
    }

    public void setDetails(PartnerApplicationDetails details) {
        this.details = details == null || details.nothingFilled() ? null : details;
    }

    public void attachOwnerAccount(UUID keycloakUserId) { this.ownerKeycloakUserId = keycloakUserId; }

    public boolean isClosed() {
        return Status.APPROVED.name().equals(status) || Status.REJECTED.name().equals(status);
    }

    public void markContacted(UUID by) { change(Status.CONTACTED, by); }

    public void approve(UUID by, UUID partnerId) {
        change(Status.APPROVED, by);
        this.partnerId = partnerId;
    }

    public void reject(UUID by, String reason) {
        change(Status.REJECTED, by);
        this.rejectReason = reason;
    }

    private void change(Status next, UUID by) {
        this.status = next.name();
        this.statusChangedBy = by;
        this.statusChangedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getCategorySlug() { return categorySlug; }
    public UUID getCityId() { return cityId; }
    public String getCityName() { return cityName; }
    public String getAddress() { return address; }
    public BigDecimal getLatitude() { return latitude; }
    public BigDecimal getLongitude() { return longitude; }
    public LocalTime getOpeningTime() { return openingTime; }
    public LocalTime getClosingTime() { return closingTime; }
    public String getOwnerFirstName() { return ownerFirstName; }
    public String getOwnerLastName() { return ownerLastName; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getComment() { return comment; }
    public String getLocale() { return locale; }
    public UUID getOwnerKeycloakUserId() { return ownerKeycloakUserId; }
    public String getStatus() { return status; }
    public String getRejectReason() { return rejectReason; }
    public UUID getPartnerId() { return partnerId; }
    public String getSource() { return source; }
    public UUID getStatusChangedBy() { return statusChangedBy; }
    public Instant getStatusChangedAt() { return statusChangedAt; }
    public Instant getCreatedAt() { return createdAt; }
    /** Никогда не null: у старых заявок колонка пустая. */
    public PartnerApplicationDetails getDetails() {
        return details == null ? PartnerApplicationDetails.EMPTY : details;
    }
}
