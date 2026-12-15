package kz.foodsave.posservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import kz.foodsave.shared.domain.softdelete.SoftDeletable;
import kz.foodsave.shared.domain.softdelete.SoftDeletion;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pos_credentials", schema = "pos")
public class PosCredentials implements SoftDeletable {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "adapter_name", nullable = false, length = 64)
    private String adapterName;

    @Column(nullable = false, columnDefinition = "text")
    private String credentials;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "sync_interval_minutes", nullable = false)
    private int syncIntervalMinutes = 10;

    @Column(name = "next_sync_at")
    private Instant nextSyncAt;

    @Column(name = "last_success_at")
    private Instant lastSuccessAt;

    @Column(name = "last_full_sync_at")
    private Instant lastFullSyncAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "last_error_at")
    private Instant lastErrorAt;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures;

    /** Мягкое отключение: кто, когда и почему (строка остаётся, ключи стёрты). */
    @Embedded
    private SoftDeletion deletion = new SoftDeletion();

    protected PosCredentials() {}

    public PosCredentials(UUID partnerId, String adapterName, String credentials) {
        this.partnerId = partnerId;
        this.adapterName = adapterName;
        this.credentials = credentials;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
        this.nextSyncAt = this.createdAt;
    }

    /** Подключить заново (в том числе после отключения): ключи новые, синхронизация — сразу. */
    public void update(String adapterName, String credentials) {
        this.adapterName = adapterName;
        this.credentials = credentials;
        this.updatedAt = Instant.now();
        if (isDeleted()) {
            restore();
            this.active = true;
        }
        this.consecutiveFailures = 0;
        this.lastError = null;
        this.lastErrorAt = null;
        this.nextSyncAt = Instant.now();
    }

    /** Мягкое отключение: строка остаётся, ключи стираются, синхронизация останавливается. */
    public void softDelete(UUID by, String byName, String reason) {
        this.credentials = "{}";
        this.active = false;
        this.nextSyncAt = null;
        markDeleted(by, byName, reason);
        this.updatedAt = Instant.now();
    }

    public void syncSucceeded(Instant at, boolean full) {
        this.lastSuccessAt = at;
        if (full) this.lastFullSyncAt = at;
        this.consecutiveFailures = 0;
        this.nextSyncAt = at.plus(java.time.Duration.ofMinutes(syncIntervalMinutes));
    }

    /** Повтор с нарастающей паузой 1, 2, 4… минут, но не реже обычного интервала. */
    public void syncFailed(Instant at, String error) {
        this.lastError = error;
        this.lastErrorAt = at;
        this.consecutiveFailures++;
        long backoff = 1L << Math.min(consecutiveFailures - 1, 10);
        this.nextSyncAt = at.plus(java.time.Duration.ofMinutes(Math.min(backoff, syncIntervalMinutes)));
    }

    public void setSyncIntervalMinutes(int minutes) {
        this.syncIntervalMinutes = minutes;
        Instant base = lastSuccessAt != null ? lastSuccessAt : Instant.now();
        Instant next = base.plus(java.time.Duration.ofMinutes(minutes));
        if (consecutiveFailures == 0 && active) this.nextSyncAt = next.isBefore(Instant.now()) ? Instant.now() : next;
    }

    public UUID getPartnerId() { return partnerId; }
    public String getAdapterName() { return adapterName; }
    public String getCredentials() { return credentials; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; this.updatedAt = Instant.now(); }
    public Instant getUpdatedAt() { return updatedAt; }
    public int getSyncIntervalMinutes() { return syncIntervalMinutes; }
    public Instant getNextSyncAt() { return nextSyncAt; }
    public Instant getLastSuccessAt() { return lastSuccessAt; }
    public Instant getLastFullSyncAt() { return lastFullSyncAt; }
    public String getLastError() { return lastError; }
    public Instant getLastErrorAt() { return lastErrorAt; }
    public int getConsecutiveFailures() { return consecutiveFailures; }
    @Override
    public SoftDeletion deletion() {
        if (deletion == null) deletion = new SoftDeletion();
        return deletion;
    }
}
