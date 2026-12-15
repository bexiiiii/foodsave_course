package kz.foodsave.loyaltyservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * FoodSave Score: 1 кг спасённой еды = 10 очков.
 * Уровни зависят от завершённых заказов, а не от бонусных начислений.
 */
@Entity
@Table(name = "user_scores", schema = "loyalty")
public class UserScore {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false)
    private long points;

    @Column(name = "food_saved_grams", nullable = false)
    private long foodSavedGrams;

    @Column(name = "orders_completed", nullable = false)
    private int ordersCompleted;

    @Column(nullable = false, length = 32)
    private String level = "NEWCOMER";

    @Column(name = "referral_code", nullable = false, unique = true, length = 16)
    private String referralCode;

    @Column(name = "referred_by")
    private UUID referredBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserScore() {}

    public UserScore(UUID userId, String referralCode) {
        this.userId = userId;
        this.referralCode = referralCode;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void addPoints(int delta, long foodGramsDelta) {
        this.points = Math.max(0, this.points + delta);
        this.foodSavedGrams = Math.max(0, this.foodSavedGrams + Math.max(0, foodGramsDelta));
        this.updatedAt = Instant.now();
    }

    /** Registers an actual pickup; adjustments and referral bonuses must not reach here. */
    public void addCompletedOrder(int delta, long foodGramsDelta) {
        addPoints(delta, foodGramsDelta);
        this.ordersCompleted += 1;
        this.level = computeLevel(this.ordersCompleted);
        this.updatedAt = Instant.now();
    }

    public static String computeLevel(int completedOrders) {
        if (completedOrders >= 250) return "FOODSAVE_LEGEND";
        if (completedOrders >= 100) return "ECO_HERO";
        if (completedOrders >= 50) return "FOOD_SAVER";
        return "NEWCOMER";
    }

    public UUID getUserId() { return userId; }
    public long getPoints() { return points; }
    public long getFoodSavedGrams() { return foodSavedGrams; }
    public int getOrdersCompleted() { return ordersCompleted; }
    public String getLevel() { return level; }
    public String getReferralCode() { return referralCode; }
    public UUID getReferredBy() { return referredBy; }
    public void setReferredBy(UUID referredBy) { this.referredBy = referredBy; this.updatedAt = Instant.now(); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
