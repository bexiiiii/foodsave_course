package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Сохранённая банковская карта покупателя.
 *
 * <p>PAN и CVV не хранятся (PCI DSS) — только токен провайдера и маскированные
 * метаданные. У FreedomPay токен это {@code pg_recurring_profile}, и выдаётся он
 * лишь после успешной оплаты: привязать карту, ничего не заплатив, там нельзя.</p>
 */
@Entity
@Table(name = "saved_cards", schema = "payments")
public class SavedCard {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "provider_token", nullable = false, length = 128)
    private String providerToken;

    /** Чей это токен: платить им можно только у того же провайдера. */
    @Column(nullable = false, length = 32)
    private String provider = "freedompay";

    @Column(length = 32)
    private String brand;

    @Column(nullable = false, length = 4)
    private String last4;

    @Column(length = 8)
    private String bin;

    @Column(name = "exp_month")
    private Short expMonth;

    @Column(name = "exp_year")
    private Short expYear;

    @Column(length = 128)
    private String holder;

    @Column(name = "issuer_country", length = 2)
    private String issuerCountry;

    @Column(name = "is_default", nullable = false)
    private boolean isDefault = false;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SavedCard() {}

    public SavedCard(UUID userId, String provider, String providerToken, String brand, String last4,
                     String bin, Short expMonth, Short expYear, String holder, String issuerCountry) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.provider = provider == null || provider.isBlank() ? "freedompay" : provider;
        this.providerToken = providerToken;
        this.brand = brand;
        this.last4 = last4;
        this.bin = bin;
        this.expMonth = expMonth;
        this.expYear = expYear;
        this.holder = holder;
        this.issuerCountry = issuerCountry;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void touch() { this.updatedAt = Instant.now(); }
    public void makeDefault() { this.isDefault = true; touch(); }
    public void unsetDefault() { this.isDefault = false; touch(); }
    public void deactivate() { this.active = false; this.isDefault = false; touch(); }

    public void updateMeta(Short expMonth, Short expYear, String holder) {
        if (expMonth != null) this.expMonth = expMonth;
        if (expYear != null) this.expYear = expYear;
        if (holder != null) this.holder = holder;
        touch();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getProviderToken() { return providerToken; }
    public String getProvider() { return provider; }
    public String getBrand() { return brand; }
    public String getLast4() { return last4; }
    public String getBin() { return bin; }
    public Short getExpMonth() { return expMonth; }
    public Short getExpYear() { return expYear; }
    public String getHolder() { return holder; }
    public String getIssuerCountry() { return issuerCountry; }
    public boolean isDefault() { return isDefault; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
