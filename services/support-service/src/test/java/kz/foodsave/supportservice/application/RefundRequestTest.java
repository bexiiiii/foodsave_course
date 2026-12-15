package kz.foodsave.supportservice.application;

import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.supportservice.domain.RefundDecisionType;
import kz.foodsave.supportservice.domain.RefundRequest;
import kz.foodsave.supportservice.domain.RefundStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefundRequestTest {

    private RefundRequest newRequest(Instant slaDue) {
        return new RefundRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                10_000L, "STALE", "spoiled", null, slaDue);
    }

    @Test
    void fullDecisionApprovesWithRequestedAmount() {
        RefundRequest r = newRequest(null);
        r.moveToReview(UUID.randomUUID());
        assertEquals(RefundStatus.UNDER_REVIEW, r.getStatus());

        r.decide(RefundDecisionType.FULL, null, false, "ok", false, UUID.randomUUID());
        assertEquals(RefundStatus.APPROVED, r.getStatus());
        assertEquals(10_000L, r.getApprovedAmountCents());
    }

    @Test
    void partialDecisionKeepsApprovedAmount() {
        RefundRequest r = newRequest(null);
        r.decide(RefundDecisionType.PARTIAL, 4_000L, true, "half", false, UUID.randomUUID());
        assertEquals(RefundStatus.APPROVED, r.getStatus());
        assertEquals(4_000L, r.getApprovedAmountCents());
        assertTrue(r.isReturnBonuses());
    }

    @Test
    void rejectGoesToRejected() {
        RefundRequest r = newRequest(null);
        r.decide(RefundDecisionType.REJECT, null, false, "no proof", false, UUID.randomUUID());
        assertEquals(RefundStatus.REJECTED, r.getStatus());
        assertEquals(0L, r.getApprovedAmountCents());
    }

    @Test
    void doubleDecisionIsRejected() {
        RefundRequest r = newRequest(null);
        r.decide(RefundDecisionType.FULL, null, false, "ok", false, UUID.randomUUID());
        assertThrows(ConflictException.class,
                () -> r.decide(RefundDecisionType.FULL, null, false, "again", false, UUID.randomUUID()));
    }

    @Test
    void approvedThenRefundedThenClosed() {
        RefundRequest r = newRequest(null);
        r.decide(RefundDecisionType.FULL, null, false, "ok", false, UUID.randomUUID());
        r.markRefunded();
        assertEquals(RefundStatus.REFUNDED, r.getStatus());
        r.close();
        assertEquals(RefundStatus.CLOSED, r.getStatus());
    }

    @Test
    void slaBreachedWhenOverdueAndNotDecided() {
        Instant past = Instant.now().minus(1, ChronoUnit.HOURS);
        RefundRequest r = newRequest(past);
        assertTrue(r.isSlaBreached(Instant.now()));

        r.decide(RefundDecisionType.FULL, null, false, "ok", false, UUID.randomUUID());
        assertFalse(r.isSlaBreached(Instant.now()));
    }
}
