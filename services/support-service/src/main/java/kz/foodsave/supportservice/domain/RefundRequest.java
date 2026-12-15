package kz.foodsave.supportservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import kz.foodsave.shared.domain.exception.ConflictException;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refund_requests", schema = "support")
public class RefundRequest {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "amount_requested_cents", nullable = false)
    private long amountRequestedCents;

    @Column(nullable = false, length = 48)
    private String reason;

    @Column(columnDefinition = "text")
    private String description;

    @Column(name = "photo_keys", columnDefinition = "text")
    private String photoKeys;   // comma-separated object-keys, ≤ 3

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RefundStatus status = RefundStatus.NEW;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_type", length = 12)
    private RefundDecisionType decisionType;

    @Column(name = "approved_amount_cents")
    private Long approvedAmountCents;

    @Column(name = "return_bonuses", nullable = false)
    private boolean returnBonuses = false;

    @Column(name = "decision_comment", columnDefinition = "text")
    private String decisionComment;

    @Column(name = "decision_internal", nullable = false)
    private boolean decisionInternal = false;

    @Column(name = "assigned_admin_id")
    private UUID assignedAdminId;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "sla_due_at")
    private Instant slaDueAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected RefundRequest() {}

    public RefundRequest(UUID orderId, UUID userId, UUID partnerId, long amountRequestedCents,
                         String reason, String description, String photoKeys, Instant slaDueAt) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.userId = userId;
        this.partnerId = partnerId;
        this.amountRequestedCents = amountRequestedCents;
        this.reason = reason;
        this.description = description;
        this.photoKeys = photoKeys;
        this.slaDueAt = slaDueAt;
        this.status = RefundStatus.NEW;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    private void transition(RefundStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new ConflictException(
                    "Illegal refund transition %s -> %s".formatted(status, next));
        }
        this.status = next;
        this.updatedAt = Instant.now();
    }

    public void moveToReview(UUID adminId) {
        transition(RefundStatus.UNDER_REVIEW);
        this.assignedAdminId = adminId;
    }

    public void requestMoreInfo(UUID adminId, String comment) {
        transition(RefundStatus.NEEDS_INFO);
        this.assignedAdminId = adminId;
        this.decisionComment = comment;
    }

    /** Применить решение администратора. Idempotency через guard состояния. */
    public void decide(RefundDecisionType type, Long approvedAmountCents, boolean returnBonuses,
                       String comment, boolean internal, UUID adminId) {
        RefundStatus target = (type == RefundDecisionType.REJECT) ? RefundStatus.REJECTED : RefundStatus.APPROVED;
        transition(target);
        this.decisionType = type;
        this.approvedAmountCents = (type == RefundDecisionType.REJECT) ? 0L
                : (type == RefundDecisionType.FULL ? amountRequestedCents : approvedAmountCents);
        this.returnBonuses = returnBonuses;
        this.decisionComment = comment;
        this.decisionInternal = internal;
        this.decidedBy = adminId;
        this.decidedAt = Instant.now();
    }

    public void markRefunded() {
        transition(RefundStatus.REFUNDED);
    }

    public void close() {
        transition(RefundStatus.CLOSED);
    }

    public boolean isSlaBreached(Instant now) {
        return slaDueAt != null && !status.isDecided() && now.isAfter(slaDueAt);
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public UUID getUserId() { return userId; }
    public UUID getPartnerId() { return partnerId; }
    public long getAmountRequestedCents() { return amountRequestedCents; }
    public String getReason() { return reason; }
    public String getDescription() { return description; }
    public String getPhotoKeys() { return photoKeys; }
    public RefundStatus getStatus() { return status; }
    public RefundDecisionType getDecisionType() { return decisionType; }
    public Long getApprovedAmountCents() { return approvedAmountCents; }
    public boolean isReturnBonuses() { return returnBonuses; }
    public String getDecisionComment() { return decisionComment; }
    public boolean isDecisionInternal() { return decisionInternal; }
    public UUID getAssignedAdminId() { return assignedAdminId; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public Instant getSlaDueAt() { return slaDueAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
