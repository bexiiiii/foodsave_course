package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_payouts", schema = "payments")
public class Payout {

    public enum Status { REQUESTED, APPROVED, PAID, REJECTED, FAILED }

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal fee = BigDecimal.ZERO;

    @Column(name = "net_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal netAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.REQUESTED;

    @Column(name = "payout_account_id", nullable = false)
    private UUID payoutAccountId;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "approved_by")
    private UUID approvedBy;

    @Column(name = "bank_reference", length = 255)
    private String bankReference;

    @Column(name = "reject_reason", length = 500)
    private String rejectReason;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected Payout() {}

    public Payout(UUID partnerId, BigDecimal amount, BigDecimal fee,
                  UUID payoutAccountId, UUID requestedBy) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.amount = amount;
        this.fee = fee == null ? BigDecimal.ZERO : fee;
        this.netAmount = amount.subtract(this.fee);
        this.payoutAccountId = payoutAccountId;
        this.requestedBy = requestedBy;
        this.requestedAt = Instant.now();
    }

    public void approve(UUID adminId) {
        if (status != Status.REQUESTED) {
            throw new IllegalStateException("Cannot approve payout in status " + status);
        }
        this.status = Status.APPROVED;
        this.approvedBy = adminId;
    }

    public void markPaid(String bankRef) {
        if (status != Status.APPROVED) {
            throw new IllegalStateException("Cannot mark paid in status " + status);
        }
        this.status = Status.PAID;
        this.bankReference = bankRef;
        this.processedAt = Instant.now();
    }

    public void reject(UUID adminId, String reason) {
        if (status != Status.REQUESTED) {
            throw new IllegalStateException("Cannot reject in status " + status);
        }
        this.status = Status.REJECTED;
        this.approvedBy = adminId;
        this.rejectReason = reason;
        this.processedAt = Instant.now();
    }

    public void markFailed(String reason) {
        this.status = Status.FAILED;
        this.rejectReason = reason;
        this.processedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getFee() { return fee; }
    public BigDecimal getNetAmount() { return netAmount; }
    public Status getStatus() { return status; }
    public UUID getPayoutAccountId() { return payoutAccountId; }
    public UUID getRequestedBy() { return requestedBy; }
    public UUID getApprovedBy() { return approvedBy; }
    public String getBankReference() { return bankReference; }
    public String getRejectReason() { return rejectReason; }
    public Instant getRequestedAt() { return requestedAt; }
    public Instant getProcessedAt() { return processedAt; }
}
