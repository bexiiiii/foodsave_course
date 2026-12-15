package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "categories", schema = "partners")
public class CuisineCategory {

    @Id
    private UUID id;

    @Column(nullable = false, length = 100, unique = true)
    private String slug;

    @Column(nullable = false, length = 255)
    private String name;        // ru name (legacy column)

    @Column(name = "name_kz", length = 255)
    private String nameKz;

    @Column(name = "name_en", length = 255)
    private String nameEn;

    @Column(name = "icon_url", length = 500)
    private String iconUrl;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "parent_slug", length = 100)
    private String parentSlug;

    @Column(nullable = false)
    private boolean hidden;

    /** ESTABLISHMENT — вид заведения (пекарня, кафе), DISH — категория блюда (десерты, выпечка). */
    @Column(nullable = false, length = 16)
    private String kind = "ESTABLISHMENT";

    protected CuisineCategory() {}

    public CuisineCategory(String slug, String nameRu, String nameKz, String nameEn,
                           String iconUrl, int sortOrder, String parentSlug) {
        this.id = UUID.randomUUID();
        this.slug = slug;
        this.name = nameRu;
        this.nameKz = nameKz;
        this.nameEn = nameEn;
        this.iconUrl = iconUrl;
        this.sortOrder = sortOrder;
        this.parentSlug = parentSlug;
        this.hidden = false;
    }

    public void update(String nameRu, String nameKz, String nameEn,
                       String iconUrl, Integer sortOrder, String parentSlug, Boolean hidden) {
        if (nameRu != null) this.name = nameRu;
        if (nameKz != null) this.nameKz = nameKz;
        if (nameEn != null) this.nameEn = nameEn;
        if (iconUrl != null) this.iconUrl = iconUrl;
        if (sortOrder != null) this.sortOrder = sortOrder;
        if (parentSlug != null) this.parentSlug = parentSlug.isBlank() ? null : parentSlug;
        if (hidden != null) this.hidden = hidden;
    }

    public UUID getId() { return id; }
    public String getSlug() { return slug; }
    public String getName() { return name; }
    public String getNameKz() { return nameKz; }
    public String getNameEn() { return nameEn; }
    public String getIconUrl() { return iconUrl; }
    public int getSortOrder() { return sortOrder; }
    public String getParentSlug() { return parentSlug; }
    public boolean isHidden() { return hidden; }
    public String getKind() { return kind == null ? "ESTABLISHMENT" : kind; }
    public void setKind(String kind) { if (kind != null && !kind.isBlank()) this.kind = kind.toUpperCase(); }
}
