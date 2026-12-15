package kz.foodsave.commissionservice.application;

import kz.foodsave.commissionservice.domain.CommissionRepositories;
import kz.foodsave.commissionservice.domain.GlobalCommission;
import kz.foodsave.commissionservice.domain.CategoryOverride;
import kz.foodsave.commissionservice.domain.PartnerOverride;
import kz.foodsave.commissionservice.grpc.PartnerCategoryClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommissionServiceTest {

    @Mock CommissionRepositories.GlobalRepo globalRepo;
    @Mock CommissionRepositories.OverrideRepo overrideRepo;
    @Mock CommissionRepositories.CategoryRepo categoryRepo;
    @Mock CommissionRepositories.HistoryRepo historyRepo;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> ops;
    @Mock PartnerCategoryClient partnerCategories;

    CommissionService service;

    @BeforeEach
    void setup() {
        lenient().when(redis.opsForValue()).thenReturn(ops);
        // Cache miss по умолчанию
        lenient().when(ops.get(anyString())).thenReturn(null);
        service = new CommissionService(globalRepo, overrideRepo, categoryRepo, historyRepo, redis,
                partnerCategories);
    }

    @Test
    void calculate_appliesGlobalRateWhenNoOverride() {
        UUID partnerId = UUID.randomUUID();
        when(overrideRepo.findById(partnerId)).thenReturn(Optional.empty());
        when(globalRepo.findById((short) 1))
                .thenReturn(Optional.of(new GlobalCommission(new BigDecimal("15.00"))));

        // 5000 ₸ * 15% = 750 ₸ платформе, 4250 ₸ партнёру (в копейках/тиынах)
        CommissionService.Calculation c = service.calculate(partnerId, 500_000L);

        assertThat(c.rateApplied()).isEqualByComparingTo("15.00");
        assertThat(c.platformAmountCents()).isEqualTo(75_000L);
        assertThat(c.partnerAmountCents()).isEqualTo(425_000L);
        assertThat(c.platformAmountCents() + c.partnerAmountCents()).isEqualTo(500_000L);
    }

    @Test
    void calculate_prefersPartnerOverride() {
        UUID partnerId = UUID.randomUUID();
        when(overrideRepo.findById(partnerId))
                .thenReturn(Optional.of(new PartnerOverride(partnerId, new BigDecimal("8.50"), null)));

        // 10000 ₸ * 8.5% = 850 ₸ платформе, 9150 партнёру
        CommissionService.Calculation c = service.calculate(partnerId, 1_000_000L);

        assertThat(c.rateApplied()).isEqualByComparingTo("8.50");
        assertThat(c.platformAmountCents()).isEqualTo(85_000L);
        assertThat(c.partnerAmountCents()).isEqualTo(915_000L);
    }

    @Test
    void calculate_roundingNeverCreatesOrLosesCents() {
        // Берём ставку, дающую дробные проценты: 17.37% от 1234 копеек
        UUID partnerId = UUID.randomUUID();
        when(overrideRepo.findById(partnerId))
                .thenReturn(Optional.of(new PartnerOverride(partnerId, new BigDecimal("17.37"), null)));

        for (long amount : new long[]{1L, 99L, 1234L, 999_999L, 1_000_000L, 1L * Integer.MAX_VALUE}) {
            CommissionService.Calculation c = service.calculate(partnerId, amount);
            // sum (partner + platform) ВСЕГДА равна total — без потери копеек
            assertThat(c.partnerAmountCents() + c.platformAmountCents())
                    .as("sum must equal total for amount=%d", amount)
                    .isEqualTo(amount);
            assertThat(c.partnerAmountCents()).isNotNegative();
            assertThat(c.platformAmountCents()).isNotNegative();
        }
    }

    @Test
    void calculate_zeroOrderAmount_returnsZeroForBoth() {
        UUID partnerId = UUID.randomUUID();
        when(overrideRepo.findById(partnerId)).thenReturn(Optional.empty());
        when(globalRepo.findById((short) 1))
                .thenReturn(Optional.of(new GlobalCommission(new BigDecimal("15.00"))));

        CommissionService.Calculation c = service.calculate(partnerId, 0L);
        assertThat(c.partnerAmountCents()).isZero();
        assertThat(c.platformAmountCents()).isZero();
    }

    @Test
    void updateGlobalRate_validatesRange() {
        // validateRate бросает до обращения к repo — stub не нужен
        UUID admin = UUID.randomUUID();
        assertThatThrownBy(() -> service.updateGlobalRate(new BigDecimal("-1.00"), admin))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateGlobalRate(new BigDecimal("101.00"), admin))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateGlobalRate(null, admin))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void effectiveFor_marksOverrideFlagCorrectly() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(overrideRepo.findById(p1))
                .thenReturn(Optional.of(new PartnerOverride(p1, new BigDecimal("12.50"), null)));
        when(overrideRepo.findById(p2)).thenReturn(Optional.empty());
        when(globalRepo.findById((short) 1))
                .thenReturn(Optional.of(new GlobalCommission(new BigDecimal("15.00"))));

        assertThat(service.effectiveFor(p1).override()).isTrue();
        assertThat(service.effectiveFor(p2).override()).isFalse();
    }

    @Test
    void calculate_appliesCategoryRateWhenPartnerHasNoOverride() {
        UUID partnerId = UUID.randomUUID();
        UUID bakery = UUID.randomUUID();
        when(overrideRepo.findById(partnerId)).thenReturn(Optional.empty());
        when(categoryRepo.count()).thenReturn(1L);
        when(partnerCategories.categoryOf(partnerId)).thenReturn(Optional.of(bakery));
        when(categoryRepo.findById(bakery))
                .thenReturn(Optional.of(new CategoryOverride(bakery, new BigDecimal("10.00"), null)));

        CommissionService.Calculation c = service.calculate(partnerId, 500_000L);

        assertThat(c.rateApplied()).isEqualByComparingTo("10.00");
        assertThat(c.platformAmountCents()).isEqualTo(50_000L);
        assertThat(c.partnerAmountCents()).isEqualTo(450_000L);
        assertThat(service.effectiveFor(partnerId).source()).isEqualTo("CATEGORY");
    }

    @Test
    void calculate_partnerOverrideBeatsCategoryRate() {
        UUID partnerId = UUID.randomUUID();
        when(overrideRepo.findById(partnerId))
                .thenReturn(Optional.of(new PartnerOverride(partnerId, new BigDecimal("8.50"), null)));

        CommissionService.Calculation c = service.calculate(partnerId, 1_000_000L);

        assertThat(c.rateApplied()).isEqualByComparingTo("8.50");
        verify(partnerCategories, never()).categoryOf(any());
    }

    @Test
    void calculate_fallsBackToGlobalWhenCategoryHasNoRate() {
        UUID partnerId = UUID.randomUUID();
        UUID cafe = UUID.randomUUID();
        when(overrideRepo.findById(partnerId)).thenReturn(Optional.empty());
        when(categoryRepo.count()).thenReturn(3L);
        when(partnerCategories.categoryOf(partnerId)).thenReturn(Optional.of(cafe));
        when(categoryRepo.findById(cafe)).thenReturn(Optional.empty());
        when(globalRepo.findById((short) 1))
                .thenReturn(Optional.of(new GlobalCommission(new BigDecimal("15.00"))));

        CommissionService.Calculation c = service.calculate(partnerId, 500_000L);

        assertThat(c.rateApplied()).isEqualByComparingTo("15.00");
    }

    @Test
    void calculate_skipsPartnerLookupWhenNoCategoryRatesExist() {
        UUID partnerId = UUID.randomUUID();
        when(overrideRepo.findById(partnerId)).thenReturn(Optional.empty());
        when(categoryRepo.count()).thenReturn(0L);
        when(globalRepo.findById((short) 1))
                .thenReturn(Optional.of(new GlobalCommission(new BigDecimal("15.00"))));

        service.calculate(partnerId, 500_000L);

        verify(partnerCategories, never()).categoryOf(any());
    }
}
