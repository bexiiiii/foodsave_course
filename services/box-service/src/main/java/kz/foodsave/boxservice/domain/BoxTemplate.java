package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "box_templates", schema = "boxes")
public class BoxTemplate {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 64)
    private String category;

    @Column(columnDefinition = "text")
    private String description;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "pickup_rules", columnDefinition = "text")
    private String pickupRules;

    @Column(name = "default_price", precision = 12, scale = 2)
    private BigDecimal defaultPrice;

    @Column(name = "default_discount_percent", precision = 5, scale = 2)
    private BigDecimal defaultDiscountPercent;

    @Column(name = "default_quantity", nullable = false)
    private int defaultQuantity = 1;

    @Column(name = "default_pickup_duration_minutes", nullable = false)
    private int defaultPickupDurationMinutes = 240;

    @Column(nullable = false)
    private boolean archived = false;

    /** Состав шаблона JSON-массивом {@link Item}. */
    @Column(name = "items_json", nullable = false, columnDefinition = "text")
    private String itemsJson = "[]";

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BoxTemplate() {}

    public BoxTemplate(UUID partnerId, String name, String category, String description,
                       String imageUrl, String pickupRules, BigDecimal defaultPrice,
                       BigDecimal defaultDiscountPercent, int defaultQuantity,
                       int defaultPickupDurationMinutes) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.name = name;
        this.category = category;
        this.description = description;
        this.imageUrl = imageUrl;
        this.pickupRules = pickupRules;
        this.defaultPrice = defaultPrice;
        this.defaultDiscountPercent = defaultDiscountPercent;
        this.defaultQuantity = Math.max(defaultQuantity, 1);
        this.defaultPickupDurationMinutes = defaultPickupDurationMinutes > 0 ? defaultPickupDurationMinutes : 240;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void touch() { this.updatedAt = Instant.now(); }
    public void markUsed() { this.lastUsedAt = Instant.now(); touch(); }
    public void archive() { this.archived = true; touch(); }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; touch(); }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; touch(); }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; touch(); }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; touch(); }
    public String getPickupRules() { return pickupRules; }
    public void setPickupRules(String pickupRules) { this.pickupRules = pickupRules; touch(); }
    public BigDecimal getDefaultPrice() { return defaultPrice; }
    public void setDefaultPrice(BigDecimal v) { this.defaultPrice = v; touch(); }
    public BigDecimal getDefaultDiscountPercent() { return defaultDiscountPercent; }
    public void setDefaultDiscountPercent(BigDecimal v) { this.defaultDiscountPercent = v; touch(); }
    public int getDefaultQuantity() { return defaultQuantity; }
    public void setDefaultQuantity(int v) { this.defaultQuantity = Math.max(v, 1); touch(); }
    public int getDefaultPickupDurationMinutes() { return defaultPickupDurationMinutes; }
    public void setDefaultPickupDurationMinutes(int v) { this.defaultPickupDurationMinutes = v > 0 ? v : 240; touch(); }
    public boolean isArchived() { return archived; }

    /** Позиция состава: из меню (menuItemId) или вписанная руками; цена и название — снимок. */
    public record Item(UUID menuItemId, String name, BigDecimal price, int quantity) {}

    private static final ObjectMapper JSON = new ObjectMapper();

    public List<Item> getItems() {
        try {
            return itemsJson == null || itemsJson.isBlank() ? List.of()
                    : JSON.readValue(itemsJson, new TypeReference<List<Item>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    public void setItems(List<Item> items) {
        try {
            this.itemsJson = JSON.writeValueAsString(items == null ? List.of() : items.stream()
                    .filter(i -> i != null && i.name() != null && !i.name().isBlank() && i.quantity() > 0).toList());
        } catch (Exception e) {
            throw new IllegalArgumentException("bad template items", e);
        }
        touch();
    }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
