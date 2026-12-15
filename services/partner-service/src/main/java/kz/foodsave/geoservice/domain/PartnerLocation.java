package kz.foodsave.geoservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_locations", schema = "geo")
public class PartnerLocation {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "city_id", nullable = false)
    private UUID cityId;

    @Column(nullable = false, precision = 10, scale = 8)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 11, scale = 8)
    private BigDecimal longitude;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PartnerLocation() {}

    public PartnerLocation(UUID partnerId, UUID cityId, BigDecimal latitude, BigDecimal longitude) {
        this.partnerId = partnerId;
        this.cityId = cityId;
        this.latitude = latitude;
        this.longitude = longitude;
        this.updatedAt = Instant.now();
    }

    public UUID getPartnerId() { return partnerId; }
    public UUID getCityId() { return cityId; }
    public void setCityId(UUID cityId) { this.cityId = cityId; this.updatedAt = Instant.now(); }
    public BigDecimal getLatitude() { return latitude; }
    public void setLatitude(BigDecimal latitude) { this.latitude = latitude; this.updatedAt = Instant.now(); }
    public BigDecimal getLongitude() { return longitude; }
    public void setLongitude(BigDecimal longitude) { this.longitude = longitude; this.updatedAt = Instant.now(); }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; this.updatedAt = Instant.now(); }
    public Instant getUpdatedAt() { return updatedAt; }
}
