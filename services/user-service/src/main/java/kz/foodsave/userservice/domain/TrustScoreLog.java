package kz.foodsave.userservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Аудит каждого начисления и штрафа Trust Score — иначе цифру не объяснить. */
@Entity
@Table(name = "trust_score_log", schema = "users")
public class TrustScoreLog {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(nullable = false)
    private int delta;

    /** COMPLETED / CANCELLED_EARLY / CANCELLED_LATE / NO_SHOW / RESTORE и т.п. */
    @Column(nullable = false, length = 50)
    private String reason;

    @Column(name = "score_after", nullable = false)
    private int scoreAfter;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TrustScoreLog() {}

    public TrustScoreLog(UUID userId, UUID orderId, int delta, String reason, int scoreAfter) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.orderId = orderId;
        this.delta = delta;
        this.reason = reason;
        this.scoreAfter = scoreAfter;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getOrderId() { return orderId; }
    public int getDelta() { return delta; }
    public String getReason() { return reason; }
    public int getScoreAfter() { return scoreAfter; }
    public Instant getCreatedAt() { return createdAt; }
}
