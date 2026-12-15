package kz.foodsave.geoservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "cities", schema = "geo")
public class City {

    @Id
    private UUID id;

    @Column(name = "name_ru", nullable = false, length = 128)
    private String nameRu;

    @Column(name = "name_kz", length = 128)
    private String nameKz;

    @Column(name = "name_en", length = 128)
    private String nameEn;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "service_paused", nullable = false)
    private boolean servicePaused = false;

    @Column(name = "pause_reason", length = 255)
    private String pauseReason;

    @Column(name = "resume_at")
    private Instant resumeAt;

    @Column(name = "notify_radius_default_m", nullable = false)
    private int notifyRadiusDefaultM = 2000;

    @Column(name = "center_latitude")
    private Double centerLatitude;

    @Column(name = "center_longitude")
    private Double centerLongitude;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected City() {}

    public City(String nameRu, String nameKz, String nameEn) {
        this.id = UUID.randomUUID();
        this.nameRu = nameRu;
        this.nameKz = nameKz;
        this.nameEn = nameEn;
        this.active = true;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public void update(String nameRu, String nameKz, String nameEn, Integer notifyRadius) {
        if (nameRu != null) this.nameRu = nameRu;
        if (nameKz != null) this.nameKz = nameKz;
        if (nameEn != null) this.nameEn = nameEn;
        if (notifyRadius != null) this.notifyRadiusDefaultM = notifyRadius;
        touch();
    }

    /** Центр города для карты; оба значения задаются только парой. */
    public void setCenter(Double latitude, Double longitude) {
        if (latitude == null || longitude == null) return;
        this.centerLatitude = latitude;
        this.centerLongitude = longitude;
        touch();
    }

    public void setActive(boolean active) { this.active = active; touch(); }

    public void pauseService(String reason, Instant resumeAt) {
        this.servicePaused = true;
        this.pauseReason = reason;
        this.resumeAt = resumeAt;
        touch();
    }

    public void resumeService() {
        this.servicePaused = false;
        this.pauseReason = null;
        this.resumeAt = null;
        touch();
    }

    public UUID getId() { return id; }
    public String getNameRu() { return nameRu; }
    public String getNameKz() { return nameKz; }
    public String getNameEn() { return nameEn; }
    public boolean isActive() { return active; }
    public boolean isServicePaused() { return servicePaused; }
    public String getPauseReason() { return pauseReason; }
    public Instant getResumeAt() { return resumeAt; }
    public int getNotifyRadiusDefaultM() { return notifyRadiusDefaultM; }
    public Double getCenterLatitude() { return centerLatitude; }
    public Double getCenterLongitude() { return centerLongitude; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
