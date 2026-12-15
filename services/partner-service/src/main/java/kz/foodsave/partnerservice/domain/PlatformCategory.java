package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "platform_categories", schema = "partners")
public class PlatformCategory {

    public enum Kind { ESTABLISHMENT, DISH, CUISINE }

    @Id
    private UUID id;

    @Column(nullable = false, length = 16)
    private String kind;

    @Column(name = "name_ru", nullable = false, length = 128)
    private String nameRu;

    @Column(name = "name_kz", length = 128)
    private String nameKz;

    @Column(name = "name_en", length = 128)
    private String nameEn;

    @Column(name = "icon_url", length = 500)
    private String iconUrl;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "on_home", nullable = false)
    private boolean onHome = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected PlatformCategory() {}

    public PlatformCategory(Kind kind, String nameRu, String nameKz, String nameEn, String iconUrl) {
        this.id = UUID.randomUUID();
        this.kind = kind.name();
        this.nameRu = nameRu;
        this.nameKz = nameKz;
        this.nameEn = nameEn;
        this.iconUrl = iconUrl;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public void update(String nameRu, String nameKz, String nameEn, String iconUrl) {
        if (nameRu != null) this.nameRu = nameRu;
        if (nameKz != null) this.nameKz = nameKz;
        if (nameEn != null) this.nameEn = nameEn;
        if (iconUrl != null) this.iconUrl = iconUrl;
        touch();
    }

    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; touch(); }
    public void setActive(boolean active) { this.active = active; touch(); }
    public void setOnHome(boolean onHome) { this.onHome = onHome; touch(); }

    public UUID getId() { return id; }
    public String getKind() { return kind; }
    public String getNameRu() { return nameRu; }
    public String getNameKz() { return nameKz; }
    public String getNameEn() { return nameEn; }
    public String getIconUrl() { return iconUrl; }
    public int getSortOrder() { return sortOrder; }
    public boolean isActive() { return active; }
    public boolean isOnHome() { return onHome; }
}
