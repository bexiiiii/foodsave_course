package kz.foodsave.advertisingservice.domain;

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
@Table(name = "campaigns", schema = "advertising")
public class Campaign {

    public enum Type { BANNER, GEO_PUSH }
    public enum Status { DRAFT, SCHEDULED, ACTIVE, PAUSED, ENDED }

    @Id
    private UUID id;

    @Column(nullable = false, length = 255)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Type type;

    @Column(length = 64)
    private String placement;

    @Column(length = 5)
    private String locale;

    @Column(name = "city_id")
    private UUID cityId;

    @Column(length = 255)
    private String title;

    @Column(columnDefinition = "text")
    private String body;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "deep_link", length = 500)
    private String deepLink;

    @Column(nullable = false)
    private int weight = 100;

    @Column(name = "geo_lat", precision = 10, scale = 8)
    private BigDecimal geoLat;

    @Column(name = "geo_lng", precision = 11, scale = 8)
    private BigDecimal geoLng;

    @Column(name = "geo_radius_meters")
    private Integer geoRadiusMeters;

    @Column(name = "frequency_cap_per_week", nullable = false)
    private int frequencyCapPerWeek = 3;

    @Column(name = "budget_total_cents")
    private Long budgetTotalCents;

    @Column(name = "spend_cents", nullable = false)
    private long spendCents = 0;

    @Column(name = "cost_per_impression_cents", nullable = false)
    private int costPerImpressionCents = 0;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.DRAFT;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by")
    private UUID createdBy;

    protected Campaign() {}

    public Campaign(String name, Type type, Instant startsAt, Instant endsAt, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.type = type;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public boolean isActiveNow() {
        if (status != Status.ACTIVE) return false;
        Instant now = Instant.now();
        if (now.isBefore(startsAt) || now.isAfter(endsAt)) return false;
        if (budgetTotalCents != null && spendCents >= budgetTotalCents) return false;
        return true;
    }

    public void activate() { this.status = Status.ACTIVE; }
    public void pause()    { this.status = Status.PAUSED; }
    public void end()      { this.status = Status.ENDED; }

    public void recordImpressionSpend() { this.spendCents += this.costPerImpressionCents; }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public Type getType() { return type; }
    public String getPlacement() { return placement; }
    public void setPlacement(String placement) { this.placement = placement; }
    public String getLocale() { return locale; }
    public void setLocale(String locale) { this.locale = locale; }
    public UUID getCityId() { return cityId; }
    public void setCityId(UUID cityId) { this.cityId = cityId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public String getDeepLink() { return deepLink; }
    public void setDeepLink(String deepLink) { this.deepLink = deepLink; }
    public int getWeight() { return weight; }
    public void setWeight(int weight) { this.weight = weight; }
    public BigDecimal getGeoLat() { return geoLat; }
    public void setGeoLat(BigDecimal geoLat) { this.geoLat = geoLat; }
    public BigDecimal getGeoLng() { return geoLng; }
    public void setGeoLng(BigDecimal geoLng) { this.geoLng = geoLng; }
    public Integer getGeoRadiusMeters() { return geoRadiusMeters; }
    public void setGeoRadiusMeters(Integer geoRadiusMeters) { this.geoRadiusMeters = geoRadiusMeters; }
    public int getFrequencyCapPerWeek() { return frequencyCapPerWeek; }
    public void setFrequencyCapPerWeek(int frequencyCapPerWeek) { this.frequencyCapPerWeek = frequencyCapPerWeek; }
    public Long getBudgetTotalCents() { return budgetTotalCents; }
    public void setBudgetTotalCents(Long budgetTotalCents) { this.budgetTotalCents = budgetTotalCents; }
    public long getSpendCents() { return spendCents; }
    public int getCostPerImpressionCents() { return costPerImpressionCents; }
    public void setCostPerImpressionCents(int costPerImpressionCents) { this.costPerImpressionCents = costPerImpressionCents; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
