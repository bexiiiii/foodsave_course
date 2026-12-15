package kz.foodsave.loyaltyservice.application;

import kz.foodsave.loyaltyservice.domain.BonusRules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Неизменяемый снимок правил бонусной программы, которым пользуются начисления.
 *
 * <p>Значения по умолчанию совпадают с тем, что засеяно миграцией в loyalty.bonus_rules:
 * пока админ ничего не поменял, начисления ведут себя как раньше.</p>
 */
public record EffectiveBonusRules(BigDecimal pointToKzt,
                                  BigDecimal cashbackPercent,
                                  BigDecimal maxPayPercent,
                                  int expiryDays,
                                  int firstOrderBonus,
                                  int referralInviterBonus,
                                  int referralInviteeBonus) {

    public static final EffectiveBonusRules DEFAULTS = new EffectiveBonusRules(
            new BigDecimal("1.00"), new BigDecimal("5.00"), new BigDecimal("50.00"),
            365, 0, 0, 0);

    public static EffectiveBonusRules of(BonusRules r) {
        if (r == null) return DEFAULTS;
        return new EffectiveBonusRules(
                r.getPointToKzt() == null ? DEFAULTS.pointToKzt : r.getPointToKzt(),
                r.getCashbackPercent() == null ? DEFAULTS.cashbackPercent : r.getCashbackPercent(),
                r.getMaxPayPercent() == null ? DEFAULTS.maxPayPercent : r.getMaxPayPercent(),
                r.getExpiryDays(), r.getFirstOrderBonus(),
                r.getReferralInviterBonus(), r.getReferralInviteeBonus());
    }

    /** Кэшбэк в бонусах с суммы в тиынах: cents * % / 100 / 100 (тиыны → тенге) / курс бонуса. */
    public int cashbackPoints(long amountCents) {
        if (amountCents <= 0 || cashbackPercent.signum() <= 0) return 0;
        // movePointLeft — точное деление на 10^4, без промежуточного округления.
        BigDecimal kzt = BigDecimal.valueOf(amountCents).multiply(cashbackPercent).movePointLeft(4);
        return kzt.divide(safeRate(), 0, RoundingMode.HALF_UP).intValue();
    }

    /** Стоимость бонусов в тенге по текущему курсу. */
    public BigDecimal pointsToKzt(long points) {
        return BigDecimal.valueOf(points).multiply(pointToKzt).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Сколько бонусов можно списать в заказ: не больше баланса и не больше
     * maxPayPercent от суммы заказа (в тиынах), округление вниз.
     */
    public long maxRedeemablePoints(long balance, long orderAmountCents) {
        if (balance <= 0 || orderAmountCents <= 0 || maxPayPercent.signum() <= 0) return 0;
        BigDecimal capKzt = BigDecimal.valueOf(orderAmountCents).multiply(maxPayPercent).movePointLeft(4);
        long capPoints = capKzt.divide(safeRate(), 0, RoundingMode.DOWN).longValue();
        return Math.min(balance, capPoints);
    }

    private BigDecimal safeRate() {
        return pointToKzt.signum() > 0 ? pointToKzt : DEFAULTS.pointToKzt;
    }
}
