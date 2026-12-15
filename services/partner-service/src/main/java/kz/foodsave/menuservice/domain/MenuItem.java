package kz.foodsave.menuservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import kz.foodsave.shared.domain.softdelete.SoftDeletable;
import kz.foodsave.shared.domain.softdelete.SoftDeletion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "menu_items", schema = "menu")
public class MenuItem implements SoftDeletable {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "external_id", length = 128)
    private String externalId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    @Column(length = 128)
    private String category;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price = BigDecimal.ZERO;

    @Column(name = "stock_quantity", nullable = false)
    private int stockQuantity = 0;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    /** Дополнительные фото, кроме основного {@link #imageUrl}. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "extra_image_urls", columnDefinition = "jsonb", nullable = false)
    private java.util.List<String> extraImageUrls = new java.util.ArrayList<>();

    @Column(name = "is_archived", nullable = false)
    private boolean archived = false;

    /** Мягкое удаление: кто, когда и почему (строка остаётся, archived = true). */
    @Embedded
    private SoftDeletion deletion = new SoftDeletion();

    /** Скрыта в POS (не путать с archived — это удалена у нас). */
    @Column(name = "is_hidden", nullable = false)
    private boolean hidden = false;

    @Column(name = "weight_grams", nullable = false)
    private int weightGrams = 0;

    @Column(name = "calories_kcal", nullable = false)
    private int caloriesKcal = 0;

    /** External ID категории в POS-системе. NULL если позиция без категории или MANUAL. */
    @Column(name = "category_external_id", length = 128)
    private String categoryExternalId;

    /**
     * Поля, исправленные вручную у позиции из кассы: синхронизация их не перезаписывает.
     * Хранится строкой через запятую, значения — из {@link #LOCKABLE}.
     */
    @Column(name = "locked_fields", nullable = false, length = 255)
    private String lockedFields = "";

    /** Последние значения из кассы — для «Вернуть из кассы». */
    @Column(name = "pos_name", length = 255)
    private String posName;

    @Column(name = "pos_description", columnDefinition = "text")
    private String posDescription;

    @Column(name = "pos_image_url", length = 500)
    private String posImageUrl;

    @Column(name = "pos_hidden")
    private Boolean posHidden;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private MenuSource source = MenuSource.MANUAL;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static final String F_NAME = "name";
    public static final String F_DESCRIPTION = "description";
    public static final String F_IMAGE = "imageUrl";
    public static final String F_CATEGORY = "category";
    public static final String F_HIDDEN = "hidden";
    public static final java.util.Set<String> LOCKABLE =
            java.util.Set.of(F_NAME, F_DESCRIPTION, F_IMAGE, F_CATEGORY, F_HIDDEN);

    protected MenuItem() {}

    public MenuItem(UUID partnerId, String name, BigDecimal price, MenuSource source) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.name = name;
        if (price != null) this.price = price;
        if (source != null) this.source = source;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void touch() { this.updatedAt = Instant.now(); }
    public void archive() { this.archived = true; touch(); }

    /** Мягкое удаление с отметкой кто/когда/почему. */
    public void archive(UUID by, String byName, String reason) {
        this.archived = true;
        markDeleted(by, byName, reason);
        touch();
    }

    @Override
    public SoftDeletion deletion() {
        if (deletion == null) deletion = new SoftDeletion();
        return deletion;
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; touch(); }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; touch(); }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; touch(); }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; touch(); }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; touch(); }
    public int getStockQuantity() { return stockQuantity; }
    public void setStockQuantity(int stockQuantity) { this.stockQuantity = stockQuantity; touch(); }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; touch(); }

    /** Все фото позиции: основное первым, затем дополнительные. */
    public java.util.List<String> getImageUrls() {
        java.util.List<String> all = new java.util.ArrayList<>();
        if (imageUrl != null) all.add(imageUrl);
        if (extraImageUrls != null) {
            for (String url : extraImageUrls) if (url != null && !url.equals(imageUrl)) all.add(url);
        }
        return all;
    }

    public void setExtraImageUrls(java.util.List<String> urls) {
        this.extraImageUrls = urls == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(urls);
        touch();
    }
    public boolean isArchived() { return archived; }
    public boolean isHidden() { return hidden; }
    public void setHidden(boolean hidden) { this.hidden = hidden; touch(); }
    public int getWeightGrams() { return weightGrams; }
    public void setWeightGrams(int weightGrams) { this.weightGrams = weightGrams; touch(); }
    public int getCaloriesKcal() { return caloriesKcal; }
    public void setCaloriesKcal(int caloriesKcal) { this.caloriesKcal = caloriesKcal; touch(); }
    public String getCategoryExternalId() { return categoryExternalId; }
    public void setCategoryExternalId(String categoryExternalId) { this.categoryExternalId = categoryExternalId; touch(); }
    public java.util.SortedSet<String> getLockedFields() {
        java.util.SortedSet<String> out = new java.util.TreeSet<>();
        if (lockedFields == null || lockedFields.isBlank()) return out;
        for (String f : lockedFields.split(",")) {
            if (!f.isBlank()) out.add(f.trim());
        }
        return out;
    }
    public boolean isLocked(String field) { return getLockedFields().contains(field); }
    public void lock(String field) {
        java.util.SortedSet<String> s = getLockedFields();
        if (LOCKABLE.contains(field) && s.add(field)) { lockedFields = String.join(",", s); touch(); }
    }
    public void unlock(String field) {
        java.util.SortedSet<String> s = getLockedFields();
        if (s.remove(field)) { lockedFields = String.join(",", s); touch(); }
    }
    public String getPosName() { return posName; }
    public String getPosDescription() { return posDescription; }
    public String getPosImageUrl() { return posImageUrl; }
    public Boolean getPosHidden() { return posHidden; }
    public void rememberPosValues(String name, String description, String imageUrl, boolean hidden) {
        this.posName = name;
        if (description != null) this.posDescription = description;
        if (imageUrl != null) this.posImageUrl = imageUrl;
        this.posHidden = hidden;
    }
    public MenuSource getSource() { return source; }
    public void setSource(MenuSource source) { this.source = source; touch(); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
