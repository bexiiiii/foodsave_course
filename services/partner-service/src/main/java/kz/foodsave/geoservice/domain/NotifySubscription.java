package kz.foodsave.geoservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notify_subscriptions", schema = "geo")
public class NotifySubscription {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "city_id")
    private UUID cityId;

    @Column(nullable = false, precision = 10, scale = 8)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 11, scale = 8)
    private BigDecimal longitude;

    // geo_point — generated в БД, в сущности не маппим

    @Column(name = "radius_m", nullable = false)
    private int radiusM = 2000;

    @Column(nullable = false)
    private boolean active = true;

    /** Адрес центра зоны для списка «Уведомить меня». Может быть пустым. */
    @Column(length = 300)
    private String address;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected NotifySubscription() {}

    public NotifySubscription(UUID userId, UUID cityId, BigDecimal latitude, BigDecimal longitude, int radiusM) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.cityId = cityId;
        this.latitude = latitude;
        this.longitude = longitude;
        this.radiusM = radiusM <= 0 ? 2000 : radiusM;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void deactivate() { this.active = false; }
    public void setAddress(String address) { this.address = address; }
    public String getAddress() { return address; }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getCityId() { return cityId; }
    public BigDecimal getLatitude() { return latitude; }
    public BigDecimal getLongitude() { return longitude; }
    public int getRadiusM() { return radiusM; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
