package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.Payout;
import kz.foodsave.paymentservice.domain.Repos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PayoutBulkApproveTest {

    private final Repos.PayoutRepo repo = mock(Repos.PayoutRepo.class);
    private final UUID admin = UUID.randomUUID();
    private PayoutService service;

    @BeforeEach
    void setUp() {
        service = new PayoutService(repo, mock(Repos.PayoutAccountRepo.class), mock(LedgerService.class),
                new BigDecimal("5000"), new BigDecimal("250"), new BigDecimal("500000"));
        when(repo.findByIdForUpdate(any())).thenReturn(Optional.empty());
    }

    private Payout stored(String amount) {
        Payout p = new Payout(UUID.randomUUID(), new BigDecimal(amount), new BigDecimal("250"),
                UUID.randomUUID(), UUID.randomUUID());
        when(repo.findByIdForUpdate(p.getId())).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    void largePayoutIsSkippedForPlainAdmin() {
        Payout small = stored("100000");
        Payout large = stored("600000");

        var result = service.bulkApprove(List.of(small.getId(), large.getId()), admin,
                PayoutService.LargeApproval.NOT_SUPER_ADMIN);

        assertThat(result.approved()).isEqualTo(1);
        assertThat(result.totalAmount()).isEqualByComparingTo("100000");
        assertThat(small.getStatus()).isEqualTo(Payout.Status.APPROVED);
        assertThat(large.getStatus()).isEqualTo(Payout.Status.REQUESTED);
        assertThat(result.skipped()).singleElement().satisfies(s -> {
            assertThat(s.payoutId()).isEqualTo(large.getId());
            assertThat(s.reason()).isEqualTo(PayoutService.SKIP_LARGE_REQUIRES_SUPER_ADMIN);
        });
    }

    @Test
    void largePayoutNeedsStepUpEvenForSuperAdmin() {
        Payout large = stored("600000");

        var result = service.bulkApprove(List.of(large.getId()), admin,
                PayoutService.LargeApproval.STEP_UP_REQUIRED);

        assertThat(result.approved()).isZero();
        assertThat(result.skipped()).singleElement()
                .extracting(PayoutService.Skipped::reason).isEqualTo(PayoutService.SKIP_STEP_UP_REQUIRED);
    }

    @Test
    void superAdminWithStepUpApprovesLargePayout() {
        Payout large = stored("600000");

        var result = service.bulkApprove(List.of(large.getId()), admin, PayoutService.LargeApproval.ALLOWED);

        assertThat(result.approved()).isEqualTo(1);
        assertThat(result.skipped()).isEmpty();
        assertThat(large.getStatus()).isEqualTo(Payout.Status.APPROVED);
    }

    @Test
    void missingAndAlreadyHandledPayoutsAreReported() {
        Payout done = stored("100000");
        done.approve(admin);
        UUID missing = UUID.randomUUID();

        var result = service.bulkApprove(List.of(done.getId(), missing), admin, PayoutService.LargeApproval.ALLOWED);

        assertThat(result.approved()).isZero();
        assertThat(result.skipped()).extracting(PayoutService.Skipped::reason)
                .containsExactly(PayoutService.SKIP_INVALID_STATUS, PayoutService.SKIP_NOT_FOUND);
    }

    @Test
    void thresholdItselfIsNotLarge() {
        Payout edge = stored("500000");

        var result = service.bulkApprove(List.of(edge.getId()), admin, PayoutService.LargeApproval.NOT_SUPER_ADMIN);

        assertThat(result.approved()).isEqualTo(1);
    }
}
