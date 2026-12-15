package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "recon_entries", schema = "payments")
public class ReconEntry {

    public enum Status { MATCHED, UNMATCHED, FAILED, NEED_REVIEW, MATCHED_MANUAL, RESOLVED }

    @Id
    private UUID id;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "internal_tx_id")
    private UUID internalTxId;

    @Column(name = "provider_tx_id", length = 128)
    private String providerTxId;

    @Column(name = "internal_amount", precision = 12, scale = 2)
    private BigDecimal internalAmount;

    @Column(name = "provider_amount", precision = 12, scale = 2)
    private BigDecimal providerAmount;

    @Column(precision = 12, scale = 2)
    private BigDecimal diff;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(columnDefinition = "text")
    private String comment;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ReconEntry() {}

    public ReconEntry(UUID runId, UUID internalTxId, String providerTxId,
                      BigDecimal internalAmount, BigDecimal providerAmount, Status status) {
        this.id = UUID.randomUUID();
        this.runId = runId;
        this.internalTxId = internalTxId;
        this.providerTxId = providerTxId;
        this.internalAmount = internalAmount;
        this.providerAmount = providerAmount;
        this.diff = (internalAmount != null && providerAmount != null)
                ? internalAmount.subtract(providerAmount) : null;
        this.status = status.name();
        this.createdAt = Instant.now();
    }

    public void manualLink(UUID internalTxId, BigDecimal internalAmount, UUID by) {
        this.internalTxId = internalTxId;
        this.internalAmount = internalAmount;
        this.diff = (internalAmount != null && providerAmount != null)
                ? internalAmount.subtract(providerAmount) : null;
        this.status = Status.MATCHED_MANUAL.name();
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
    }

    public void resolve(String comment, UUID by) {
        this.status = Status.RESOLVED.name();
        this.comment = comment;
        this.resolvedBy = by;
        this.resolvedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getRunId() { return runId; }
    public UUID getInternalTxId() { return internalTxId; }
    public String getProviderTxId() { return providerTxId; }
    public BigDecimal getInternalAmount() { return internalAmount; }
    public BigDecimal getProviderAmount() { return providerAmount; }
    public BigDecimal getDiff() { return diff; }
    public String getStatus() { return status; }
    public String getComment() { return comment; }
    public UUID getResolvedBy() { return resolvedBy; }
    public Instant getResolvedAt() { return resolvedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
