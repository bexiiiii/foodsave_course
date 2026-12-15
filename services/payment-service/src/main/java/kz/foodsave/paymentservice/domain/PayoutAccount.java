package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_payout_accounts", schema = "payments")
public class PayoutAccount {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false, unique = true)
    private UUID partnerId;

    @Column(name = "bank_name", nullable = false, length = 255)
    private String bankName;

    @Column(nullable = false, length = 34)
    private String iban;

    @Column(nullable = false, length = 12)
    private String bin;

    @Column(nullable = false, length = 255)
    private String beneficiary;

    @Column(nullable = false, length = 3)
    private String currency = "KZT";

    @Column(name = "is_verified", nullable = false)
    private boolean verified = false;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PayoutAccount() {}

    public PayoutAccount(UUID partnerId, String bankName, String iban, String bin, String beneficiary) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.bankName = bankName;
        this.iban = iban;
        this.bin = bin;
        this.beneficiary = beneficiary;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void update(String bankName, String iban, String bin, String beneficiary) {
        this.bankName = bankName;
        this.iban = iban;
        this.bin = bin;
        this.beneficiary = beneficiary;
        this.verified = false;        // изменение реквизитов сбрасывает верификацию
        this.verifiedBy = null;
        this.verifiedAt = null;
        this.updatedAt = Instant.now();
    }

    public void verify(UUID adminId) {
        this.verified = true;
        this.verifiedBy = adminId;
        this.verifiedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getBankName() { return bankName; }
    public String getIban() { return iban; }
    public String getBin() { return bin; }
    public String getBeneficiary() { return beneficiary; }
    public String getCurrency() { return currency; }
    public boolean isVerified() { return verified; }
    public Instant getCreatedAt() { return createdAt; }
}
