package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_runs", schema = "payments")
public class ReconciliationRun {

    @Id
    private UUID id;

    @Column(nullable = false, length = 32)
    private String provider;

    @Column(name = "period_from", nullable = false)
    private Instant periodFrom;

    @Column(name = "period_to", nullable = false)
    private Instant periodTo;

    @Column(nullable = false)
    private int total;
    @Column(nullable = false)
    private int matched;
    @Column(nullable = false)
    private int unmatched;
    @Column(nullable = false)
    private int failed;
    @Column(name = "need_review", nullable = false)
    private int needReview;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ReconciliationRun() {}

    public ReconciliationRun(String provider, Instant from, Instant to, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.provider = provider;
        this.periodFrom = from;
        this.periodTo = to;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void setCounters(int total, int matched, int unmatched, int failed, int needReview) {
        this.total = total; this.matched = matched; this.unmatched = unmatched;
        this.failed = failed; this.needReview = needReview;
    }

    public UUID getId() { return id; }
    public String getProvider() { return provider; }
    public Instant getPeriodFrom() { return periodFrom; }
    public Instant getPeriodTo() { return periodTo; }
    public int getTotal() { return total; }
    public int getMatched() { return matched; }
    public int getUnmatched() { return unmatched; }
    public int getFailed() { return failed; }
    public int getNeedReview() { return needReview; }
    public Instant getCreatedAt() { return createdAt; }
}
