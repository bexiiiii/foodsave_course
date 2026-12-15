package kz.foodsave.boxservice.domain;

import org.hibernate.annotations.DynamicUpdate;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "boxes", schema = "boxes")
// UPDATE только изменённых колонок: правка партнёра (название, скрыть/показать) читает бокс
// без блокировки и раньше записывала обратно и quantity_available — затирала списание
// от покупки, совершённой в это же время, и бокс продавался лишний раз.
@DynamicUpdate
public class Box {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price = BigDecimal.ZERO;

    @Column(name = "quantity_available", nullable = false)
    private int quantityAvailable;

    /** Сколько боксов выставили изначально — знаменатель «осталось X из Y». */
    @Column(name = "quantity_total", nullable = false)
    private int quantityTotal;

    @Column(name = "pickup_window_start", nullable = false)
    private Instant pickupWindowStart;

    @Column(name = "pickup_window_end", nullable = false)
    private Instant pickupWindowEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_mode", nullable = false, length = 16)
    private PricingMode pricingMode = PricingMode.MANUAL;

    @Column(name = "discount_percent", precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "image_urls", columnDefinition = "jsonb", nullable = false)
    private List<String> imageUrls = new ArrayList<>();

    public List<String> getImageUrls() {
        return imageUrls == null || imageUrls.isEmpty()
                ? (imageUrl == null ? List.of() : List.of(imageUrl)) : List.copyOf(imageUrls);
    }

    public void setImageUrls(List<String> urls) {
        imageUrls = urls == null ? new ArrayList<>() : new ArrayList<>(urls);
        if (!imageUrls.isEmpty()) imageUrl = imageUrls.getFirst();
        touch();
    }

    @Column(name = "original_price", precision = 12, scale = 2)
    private BigDecimal originalPrice;

    /** vegan, vegetarian, halal, lactose_free, gluten_free. */
    @Column(name = "dietary_tags", columnDefinition = "text[]", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.ARRAY)
    private String[] dietaryTags = new String[0];

    /** Категории блюд: pastry, dessert, ready, coffee… — слаги каталога с kind=DISH. */
    @Column(name = "food_categories", columnDefinition = "text[]", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.ARRAY)
    private String[] foodCategories = new String[0];

    public List<String> getDietaryTags() {
        return dietaryTags == null ? List.of() : List.of(dietaryTags);
    }

    public void setDietaryTags(List<String> tags) {
        dietaryTags = tags == null ? new String[0] : tags.stream().distinct().toArray(String[]::new);
        touch();
    }

    public List<String> getFoodCategories() {
        return foodCategories == null ? List.of() : List.of(foodCategories);
    }

    public void setFoodCategories(List<String> slugs) {
        foodCategories = slugs == null ? new String[0] : slugs.stream().distinct().toArray(String[]::new);
        touch();
    }

    @Column(name = "partner_name", length = 255)
    private String partnerNameDenorm;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BoxStatus status = BoxStatus.AVAILABLE;

    @Column(nullable = false)
    private boolean hidden = false;

    @Column(name = "available_days", length = 32)
    private String availableDays;

    @Column(name = "pickup_from")
    private java.time.LocalTime pickupFrom;

    @Column(name = "pickup_to")
    private java.time.LocalTime pickupTo;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Лента прогревает состав у каждого бокса: пачкой одним IN-запросом, а не N штук.
    @org.hibernate.annotations.BatchSize(size = 100)
    @OneToMany(mappedBy = "box", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<BoxItem> items = new ArrayList<>();

    protected Box() {}

    public Box(UUID partnerId, String title, BigDecimal price, int quantity,
               Instant pickupStart, Instant pickupEnd) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.title = title;
        if (price != null) this.price = price;
        this.quantityAvailable = quantity;
        this.quantityTotal = quantity;
        this.pickupWindowStart = pickupStart;
        this.pickupWindowEnd = pickupEnd;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
        recomputeStatus();
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public void decrementQuantity(int by) {
        if (by <= 0) return;
        if (this.quantityAvailable < by) {
            throw new IllegalStateException("Insufficient stock");
        }
        this.quantityAvailable -= by;
        recomputeStatus();
        touch();
    }

    public void incrementQuantity(int by) {
        if (by <= 0) return;
        this.quantityAvailable += by;
        recomputeStatus();
        touch();
    }

    public void recomputeStatus() {
        if (this.status == BoxStatus.ARCHIVED) return;
        if (this.hidden) {
            this.status = BoxStatus.UNAVAILABLE;
            return;
        }
        this.status = this.quantityAvailable <= 0 ? BoxStatus.SOLD_OUT : BoxStatus.AVAILABLE;
    }

    public void hide() { this.hidden = true; recomputeStatus(); touch(); }
    public void show() { this.hidden = false; recomputeStatus(); touch(); }

    public void addItem(BoxItem item) {
        item.attachTo(this);
        this.items.add(item);
        touch();
    }

    public void clearItems() {
        this.items.clear();
        touch();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; touch(); }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; touch(); }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; touch(); }
    public BigDecimal getOriginalPrice() { return originalPrice; }
    public void setOriginalPrice(BigDecimal p) { this.originalPrice = p; touch(); }
    public String getPartnerNameDenorm() { return partnerNameDenorm; }
    public void setPartnerNameDenorm(String n) { this.partnerNameDenorm = n; touch(); }
    public int getQuantityTotal() { return Math.max(quantityTotal, quantityAvailable); }

    /** Пополнение партии поднимает и знаменатель, иначе «12 из 10». */
    public void setQuantityTotal(int total) { this.quantityTotal = total; }

    public int getQuantityAvailable() { return quantityAvailable; }
    public void setQuantityAvailable(int q) {
        this.quantityAvailable = q;
        if (q > this.quantityTotal) this.quantityTotal = q;
        recomputeStatus();
        touch();
    }
    public Instant getPickupWindowStart() { return pickupWindowStart; }
    public void setPickupWindowStart(Instant t) { this.pickupWindowStart = t; touch(); }
    public Instant getPickupWindowEnd() { return pickupWindowEnd; }
    public void setPickupWindowEnd(Instant t) { this.pickupWindowEnd = t; touch(); }
    public PricingMode getPricingMode() { return pricingMode; }
    public void setPricingMode(PricingMode m) { this.pricingMode = m; touch(); }
    public BigDecimal getDiscountPercent() { return discountPercent; }

    /**
     * Скидка, которую видит покупатель. У бокса с ценой, заданной вручную, процент не
     * записан, хотя полная цена выше — тогда считаем его из цен, иначе такой бокс
     * остаётся без значка скидки и в списке стоит ниже боксов с записанным процентом.
     */
    public BigDecimal effectiveDiscountPercent() {
        if (discountPercent != null && discountPercent.signum() > 0) return discountPercent;
        if (price == null || originalPrice == null || originalPrice.signum() <= 0
                || price.compareTo(originalPrice) >= 0) {
            return discountPercent;
        }
        return originalPrice.subtract(price).multiply(BigDecimal.valueOf(100))
                .divide(originalPrice, 0, java.math.RoundingMode.HALF_UP);
    }
    public void setDiscountPercent(BigDecimal d) { this.discountPercent = d; touch(); }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; touch(); }
    public BoxStatus getStatus() { return status; }
    public boolean isHidden() { return hidden; }
    public List<BoxItem> getItems() { return items; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getAvailableDays() { return availableDays; }
    public void setAvailableDays(String availableDays) { this.availableDays = availableDays; touch(); }
    public java.time.LocalTime getPickupFrom() { return pickupFrom; }
    public void setPickupFrom(java.time.LocalTime pickupFrom) { this.pickupFrom = pickupFrom; touch(); }
    public java.time.LocalTime getPickupTo() { return pickupTo; }
    public void setPickupTo(java.time.LocalTime pickupTo) { this.pickupTo = pickupTo; touch(); }
}
