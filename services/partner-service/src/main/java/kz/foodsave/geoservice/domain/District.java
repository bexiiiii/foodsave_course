package kz.foodsave.geoservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "districts", schema = "geo")
public class District {

    @Id
    private UUID id;

    @Column(name = "city_id", nullable = false)
    private UUID cityId;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "boundary_geojson", columnDefinition = "text")
    private String boundaryGeojson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected District() {}

    public District(UUID cityId, String name, String boundaryGeojson) {
        this.id = UUID.randomUUID();
        this.cityId = cityId;
        this.name = name;
        this.boundaryGeojson = boundaryGeojson;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void setActive(boolean active) { this.active = active; }
    public void rename(String name) { this.name = name; }
    /** null — убрать границу; район остаётся, но в аналитике дефицита без полигона. */
    public void setBoundaryGeojson(String boundaryGeojson) { this.boundaryGeojson = boundaryGeojson; }

    public UUID getId() { return id; }
    public UUID getCityId() { return cityId; }
    public String getName() { return name; }
    public boolean isActive() { return active; }
    public String getBoundaryGeojson() { return boundaryGeojson; }
    public Instant getCreatedAt() { return createdAt; }
}
