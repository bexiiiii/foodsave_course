package kz.foodsave.posservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Что последний раз ушло в меню по позиции кассы. По отпечатку полей синхронизация
 * шлёт только изменения; пропавшая из кассы позиция помечается removed (строка остаётся).
 */
@Entity
@Table(name = "item_snapshots", schema = "pos")
public class PosItemSnapshot {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "external_id", nullable = false, length = 128)
    private String externalId;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(precision = 12, scale = 2)
    private BigDecimal price;

    @Column(name = "category_external_id", length = 128)
    private String categoryExternalId;

    @Column(nullable = false)
    private boolean removed;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PosItemSnapshot() {}

    public PosItemSnapshot(UUID partnerId, String externalId) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.externalId = externalId;
        this.updatedAt = Instant.now();
    }

    public void record(String fingerprint, String name, BigDecimal price, String categoryExternalId) {
        this.fingerprint = fingerprint;
        this.name = name == null || name.isBlank() ? externalId : (name.length() > 255 ? name.substring(0, 255) : name);
        this.price = price;
        this.categoryExternalId = categoryExternalId;
        this.removed = false;
        this.updatedAt = Instant.now();
    }

    public void markRemoved() {
        this.removed = true;
        this.updatedAt = Instant.now();
    }

    public String getExternalId() { return externalId; }
    public String getFingerprint() { return fingerprint; }
    public String getName() { return name; }
    public BigDecimal getPrice() { return price; }
    public String getCategoryExternalId() { return categoryExternalId; }
    public boolean isRemoved() { return removed; }
}
