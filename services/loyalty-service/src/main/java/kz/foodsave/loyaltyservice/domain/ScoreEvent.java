package kz.foodsave.loyaltyservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "score_events", schema = "loyalty")
public class ScoreEvent {

    public static final String REASON_ORDER_COMPLETED = "ORDER_COMPLETED";
    public static final String REASON_REFERRAL = "REFERRAL";
    public static final String REASON_ACHIEVEMENT = "ACHIEVEMENT";
    public static final String REASON_ADJUSTMENT = "ADJUSTMENT";
    /** Бонус приглашённому за его первый завершённый заказ. */
    public static final String REASON_REFERRAL_INVITEE = "REFERRAL_INVITEE";
    /** Бонус за первый завершённый заказ (BonusRules.firstOrderBonus). */
    public static final String REASON_FIRST_ORDER = "FIRST_ORDER_BONUS";
    public static final String REASON_BONUS_REFUND = "BONUS_REFUND";

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "delta_points", nullable = false)
    private int deltaPoints;

    @Column(nullable = false, length = 64)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Админ, проводивший ручную корректировку; null — системное начисление. */
    @Column(name = "created_by")
    private UUID createdBy;

    /** Полный текст причины корректировки (в reason он обрезан до 64 символов). */
    @Column(length = 500)
    private String note;

    protected ScoreEvent() {}

    public ScoreEvent(UUID userId, UUID orderId, int deltaPoints, String reason,
                      UUID createdBy, String note) {
        this(userId, orderId, deltaPoints, reason);
        this.createdBy = createdBy;
        this.note = note == null || note.length() <= 500 ? note : note.substring(0, 500);
    }

    public ScoreEvent(UUID userId, UUID orderId, int deltaPoints, String reason) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.orderId = orderId;
        this.deltaPoints = deltaPoints;
        this.reason = reason;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getOrderId() { return orderId; }
    public int getDeltaPoints() { return deltaPoints; }
    public String getReason() { return reason; }
    public Instant getCreatedAt() { return createdAt; }
    public UUID getCreatedBy() { return createdBy; }
    public String getNote() { return note; }
}
