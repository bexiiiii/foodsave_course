package kz.foodsave.loyaltyservice.application;

import kz.foodsave.loyaltyservice.domain.Promocode;
import kz.foodsave.loyaltyservice.domain.Repos;
import kz.foodsave.loyaltyservice.grpc.UserNames;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoyaltyServicePromoTest {

    @Mock Repos.UserScoreRepo scores;
    @Mock Repos.ScoreEventRepo events;
    @Mock Repos.PromocodeRepo promos;
    @Mock Repos.BonusRulesRepo bonusRules;
    @Mock Repos.ReferralCampaignRepo campaigns;
    @Mock Repos.UserAchievementRepo achievements;
    @Mock UserNames names;

    LoyaltyService service;

    @BeforeEach
    void setup() {
        service = new LoyaltyService(scores, events, promos, bonusRules, campaigns, achievements, names);
    }

    private Promocode promo(Promocode.Type type, BigDecimal value) {
        return new Promocode("CODE10", type, value,
                Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(3600),
                UUID.randomUUID());
    }

    @Test
    void percentage_appliesCorrectDiscountAndCapsAtOrderTotal() {
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(promo(Promocode.Type.PERCENTAGE, new BigDecimal("10"))));

        // 10% от 1000_00 копеек = 10000
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 1_000_00L);
        assertThat(r.valid()).isTrue();
        assertThat(r.discountCents()).isEqualTo(10_000L);
    }

    @Test
    void percentage_cappedAtOrderAmount() {
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(promo(Promocode.Type.PERCENTAGE, new BigDecimal("150"))));
        // невалидно по сути, но не должно списать > total
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 100_00L);
        assertThat(r.valid()).isTrue();
        assertThat(r.discountCents()).isLessThanOrEqualTo(100_00L);
    }

    @Test
    void fixed_appliesValueAsCents() {
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(promo(Promocode.Type.FIXED, new BigDecimal("50"))));
        // FIXED value=50 (валюты) => 5000 копеек скидки
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 1_000_00L);
        assertThat(r.valid()).isTrue();
        assertThat(r.discountCents()).isEqualTo(5_000L);
    }

    @Test
    void freeBox_discountEqualsOrderAmount() {
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(promo(Promocode.Type.FREE_BOX, BigDecimal.ZERO)));
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 1_000_00L);
        assertThat(r.valid()).isTrue();
        assertThat(r.discountCents()).isEqualTo(1_000_00L);
    }

    @Test
    void notFound_returnsInvalid() {
        when(promos.findByCode("MISS")).thenReturn(Optional.empty());
        LoyaltyService.ApplyResult r = service.validatePromo("MISS", 1_000_00L);
        assertThat(r.valid()).isFalse();
        assertThat(r.errorCode()).isEqualTo("PROMO_NOT_FOUND");
    }

    @Test
    void inactive_returnsInvalid() {
        Promocode p = promo(Promocode.Type.PERCENTAGE, new BigDecimal("10"));
        p.setActive(false);
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(p));
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 1_000_00L);
        assertThat(r.valid()).isFalse();
        assertThat(r.errorCode()).isEqualTo("PROMO_INACTIVE");
    }

    @Test
    void expired_returnsInvalid() {
        Promocode p = new Promocode("X", Promocode.Type.PERCENTAGE, new BigDecimal("10"),
                Instant.now().minusSeconds(7200),
                Instant.now().minusSeconds(60),    // истёк час назад
                UUID.randomUUID());
        when(promos.findByCode("X")).thenReturn(Optional.of(p));
        LoyaltyService.ApplyResult r = service.validatePromo("X", 1_000_00L);
        assertThat(r.valid()).isFalse();
    }

    @Test
    void maxUsesReached_returnsInvalid() {
        Promocode p = promo(Promocode.Type.PERCENTAGE, new BigDecimal("10"));
        p.setMaxUses(1);
        p.incrementUses(); // == 1 == max
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(p));
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 1_000_00L);
        assertThat(r.valid()).isFalse();
    }

    @Test
    void belowMinOrderAmount_returnsInvalid() {
        Promocode p = promo(Promocode.Type.PERCENTAGE, new BigDecimal("10"));
        p.setMinOrderAmount(new BigDecimal("500"));  // 500 валюты => 50000 копеек
        when(promos.findByCode("CODE10")).thenReturn(Optional.of(p));
        LoyaltyService.ApplyResult r = service.validatePromo("CODE10", 100_00L);  // 100 валюты
        assertThat(r.valid()).isFalse();
        assertThat(r.errorCode()).isEqualTo("PROMO_MIN_AMOUNT");
    }
}
