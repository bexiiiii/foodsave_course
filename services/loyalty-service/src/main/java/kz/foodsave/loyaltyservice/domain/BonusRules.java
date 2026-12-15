package kz.foodsave.loyaltyservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Singleton-настройки бонусной программы (screen 63). id всегда = 1. */
@Entity
@Table(name = "bonus_rules", schema = "loyalty")
public class BonusRules {

    @Id
    private Short id = 1;

    @Column(name = "point_to_kzt", nullable = false, precision = 10, scale = 2)
    private BigDecimal pointToKzt = new BigDecimal("1.00");

    @Column(name = "cashback_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal cashbackPercent = new BigDecimal("5.00");

    @Column(name = "max_pay_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal maxPayPercent = new BigDecimal("50.00");

    @Column(name = "expiry_days", nullable = false)
    private int expiryDays = 365;

    @Column(name = "first_order_bonus", nullable = false)
    private int firstOrderBonus = 0;

    @Column(name = "referral_inviter_bonus", nullable = false)
    private int referralInviterBonus = 0;

    @Column(name = "referral_invitee_bonus", nullable = false)
    private int referralInviteeBonus = 0;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected BonusRules() {}

    public void update(BigDecimal pointToKzt, BigDecimal cashbackPercent, BigDecimal maxPayPercent,
                       int expiryDays, int firstOrderBonus, int referralInviterBonus,
                       int referralInviteeBonus, UUID by) {
        this.pointToKzt = pointToKzt;
        this.cashbackPercent = cashbackPercent;
        this.maxPayPercent = maxPayPercent;
        this.expiryDays = expiryDays;
        this.firstOrderBonus = firstOrderBonus;
        this.referralInviterBonus = referralInviterBonus;
        this.referralInviteeBonus = referralInviteeBonus;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public Short getId() { return id; }
    public BigDecimal getPointToKzt() { return pointToKzt; }
    public BigDecimal getCashbackPercent() { return cashbackPercent; }
    public BigDecimal getMaxPayPercent() { return maxPayPercent; }
    public int getExpiryDays() { return expiryDays; }
    public int getFirstOrderBonus() { return firstOrderBonus; }
    public int getReferralInviterBonus() { return referralInviterBonus; }
    public int getReferralInviteeBonus() { return referralInviteeBonus; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
}
