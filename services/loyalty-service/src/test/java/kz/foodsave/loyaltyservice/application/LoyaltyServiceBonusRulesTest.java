package kz.foodsave.loyaltyservice.application;

import kz.foodsave.loyaltyservice.domain.BonusRules;
import kz.foodsave.loyaltyservice.domain.ReferralCampaign;
import kz.foodsave.loyaltyservice.domain.Repos;
import kz.foodsave.loyaltyservice.domain.ScoreEvent;
import kz.foodsave.loyaltyservice.domain.UserScore;
import kz.foodsave.loyaltyservice.grpc.UserNames;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoyaltyServiceBonusRulesTest {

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

    private BonusRules rules(String cashback, int firstOrder, int inviter, int invitee) {
        BonusRules r = mock(BonusRules.class);
        when(r.getPointToKzt()).thenReturn(new BigDecimal("1.00"));
        when(r.getCashbackPercent()).thenReturn(new BigDecimal(cashback));
        when(r.getMaxPayPercent()).thenReturn(new BigDecimal("50.00"));
        when(r.getExpiryDays()).thenReturn(365);
        when(r.getFirstOrderBonus()).thenReturn(firstOrder);
        when(r.getReferralInviterBonus()).thenReturn(inviter);
        when(r.getReferralInviteeBonus()).thenReturn(invitee);
        return r;
    }

    private Map<String, ScoreEvent> savedByReason() {
        ArgumentCaptor<ScoreEvent> captor = ArgumentCaptor.forClass(ScoreEvent.class);
        verify(events, org.mockito.Mockito.atLeast(0)).save(captor.capture());
        return captor.getAllValues().stream()
                .collect(Collectors.toMap(ScoreEvent::getReason, Function.identity()));
    }

    @Test
    void refundBonus_usesCashbackPercentFromRules() {
        BonusRules r = rules("10.00", 0, 0, 0);
        when(bonusRules.findById((short) 1)).thenReturn(Optional.of(r));
        UUID user = UUID.randomUUID();
        UserScore s = new UserScore(user, "AAAA2222");
        when(scores.findById(user)).thenReturn(Optional.of(s));

        service.creditRefundBonus(user, UUID.randomUUID(), 1_000_00L);   // 1000 ₸ * 10% = 100

        assertThat(s.getPoints()).isEqualTo(100);
    }

    @Test
    void missingRules_fallBackToDefaults() {
        when(bonusRules.findById((short) 1)).thenReturn(Optional.empty());
        assertThat(service.effectiveRules()).isEqualTo(EffectiveBonusRules.DEFAULTS);
    }

    @Test
    void rulesAreCachedUntilUpdated() {
        BonusRules r = rules("5.00", 0, 0, 0);
        when(bonusRules.findById((short) 1)).thenReturn(Optional.of(r));

        service.effectiveRules();
        service.effectiveRules();
        verify(bonusRules, times(1)).findById((short) 1);

        service.updateRules(new BigDecimal("2.00"), new BigDecimal("7.00"), new BigDecimal("30.00"),
                90, 50, 200, 100, UUID.randomUUID());
        service.effectiveRules();
        // updateRules читает строку сам (1) и сбрасывает кэш → следующее чтение снова идёт в базу (1)
        verify(bonusRules, times(3)).findById((short) 1);
    }

    @Test
    void firstOrder_grantsFirstOrderAndReferralBonusesFromLiveCampaign() {
        BonusRules r = rules("5.00", 30, 100, 50);
        when(bonusRules.findById((short) 1)).thenReturn(Optional.of(r));
        UUID inviterId = UUID.randomUUID();
        UUID inviteeId = UUID.randomUUID();
        UserScore invitee = new UserScore(inviteeId, "BBBB3333");
        invitee.setReferredBy(inviterId);
        UserScore inviter = new UserScore(inviterId, "CCCC4444");
        when(scores.findById(inviteeId)).thenReturn(Optional.of(invitee));
        when(scores.findById(inviterId)).thenReturn(Optional.of(inviter));
        when(events.countByUserIdAndReason(inviteeId, ScoreEvent.REASON_ORDER_COMPLETED)).thenReturn(1L);

        Instant now = Instant.now();
        ReferralCampaign older = new ReferralCampaign("old", 300, 150, "ALL",
                now.minusSeconds(86_400), null, true, null);
        ReferralCampaign newer = new ReferralCampaign("new", 500, 250, "ALL",
                now.minusSeconds(3_600), null, true, null);
        ReferralCampaign future = new ReferralCampaign("future", 900, 900, "ALL",
                now.plusSeconds(3_600), null, true, null);
        when(campaigns.findByActiveTrue()).thenReturn(List.of(older, newer, future));

        UUID orderId = UUID.randomUUID();
        service.awardForOrderCompleted(inviteeId, orderId, 1000);

        Map<String, ScoreEvent> saved = savedByReason();
        assertThat(saved.get(ScoreEvent.REASON_FIRST_ORDER).getDeltaPoints()).isEqualTo(30);
        assertThat(saved.get(ScoreEvent.REASON_REFERRAL_INVITEE).getDeltaPoints()).isEqualTo(250);
        assertThat(saved.get(ScoreEvent.REASON_REFERRAL).getDeltaPoints()).isEqualTo(500);
        assertThat(saved.get(ScoreEvent.REASON_REFERRAL).getUserId()).isEqualTo(inviterId);
        assertThat(saved.get(ScoreEvent.REASON_REFERRAL).getOrderId()).isEqualTo(orderId);
        // 10 очков за 1 кг + 30 за первый заказ + 250 приглашённому
        assertThat(invitee.getPoints()).isEqualTo(10 + 30 + 250);
        assertThat(inviter.getPoints()).isEqualTo(500);
    }

    @Test
    void referralBonus_fallsBackToRulesWithoutLiveCampaign() {
        BonusRules r = rules("5.00", 0, 100, 50);
        when(bonusRules.findById((short) 1)).thenReturn(Optional.of(r));
        ReferralCampaign paused = new ReferralCampaign("paused", 999, 999, "ALL",
                Instant.now().minusSeconds(60), null, false, null);
        when(campaigns.findByActiveTrue()).thenReturn(List.of(paused));   // isLiveNow=false

        LoyaltyService.ReferralBonus bonus = service.referralBonusNow(Instant.now());

        assertThat(bonus.campaignId()).isNull();
        assertThat(bonus.inviterBonus()).isEqualTo(100);
        assertThat(bonus.inviteeBonus()).isEqualTo(50);
    }

    @Test
    void defaultRules_doNotChangeOrderAward() {
        when(bonusRules.findById((short) 1)).thenReturn(Optional.empty());
        when(campaigns.findByActiveTrue()).thenReturn(List.of());
        UUID inviteeId = UUID.randomUUID();
        UserScore invitee = new UserScore(inviteeId, "DDDD5555");
        invitee.setReferredBy(UUID.randomUUID());
        when(scores.findById(inviteeId)).thenReturn(Optional.of(invitee));
        when(events.countByUserIdAndReason(inviteeId, ScoreEvent.REASON_ORDER_COMPLETED)).thenReturn(1L);

        service.awardForOrderCompleted(inviteeId, UUID.randomUUID(), 1000);

        verify(events, never()).save(any(ScoreEvent.class));
        assertThat(invitee.getPoints()).isEqualTo(10);
    }

    @Test
    void adjust_recordsAdminAndFullReason() {
        UUID user = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        when(scores.findById(user)).thenReturn(Optional.of(new UserScore(user, "EEEE6666")));

        service.adjust(user, 40, "Компенсация за опоздание", admin);

        ScoreEvent e = savedByReason().get("ADJUSTMENT:Компенсация за опоздание");
        assertThat(e.getCreatedBy()).isEqualTo(admin);
        assertThat(e.getNote()).isEqualTo("Компенсация за опоздание");
        assertThat(e.getDeltaPoints()).isEqualTo(40);
    }

    @Test
    void effectiveRules_cashbackAndRedeemCap() {
        EffectiveBonusRules r = new EffectiveBonusRules(new BigDecimal("2.00"), new BigDecimal("5.00"),
                new BigDecimal("50.00"), 365, 0, 0, 0);
        // 1000 ₸ * 5% = 50 ₸ = 25 бонусов по курсу 2 ₸
        assertThat(r.cashbackPoints(1_000_00L)).isEqualTo(25);
        // 50% от 1000 ₸ = 500 ₸ = 250 бонусов, но баланс 100
        assertThat(r.maxRedeemablePoints(100, 1_000_00L)).isEqualTo(100);
        assertThat(r.maxRedeemablePoints(10_000, 1_000_00L)).isEqualTo(250);
        assertThat(r.pointsToKzt(10)).isEqualByComparingTo("20.00");
    }
}
