package kz.foodsave.supportservice.application;

import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.supportservice.domain.RefundDecisionType;
import kz.foodsave.supportservice.domain.RefundRequest;
import kz.foodsave.supportservice.domain.RefundRequestRepository;
import kz.foodsave.supportservice.domain.RefundStatus;
import kz.foodsave.supportservice.domain.SupportAuditRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RefundBySupportTest {

    private final RefundRequestRepository refunds = mock(RefundRequestRepository.class);
    private final RefundService svc = new RefundService(refunds, mock(SupportAuditRepository.class),
            new SlaPolicy(24), mock(EventPublisher.class));

    /** save → findById возвращает сохранённый объект (как persistence context). */
    private void wireSave() {
        AtomicReference<RefundRequest> saved = new AtomicReference<>();
        when(refunds.save(any(RefundRequest.class))).thenAnswer(inv -> {
            RefundRequest r = inv.getArgument(0);
            saved.set(r);
            return r;
        });
        when(refunds.findById(any())).thenAnswer(inv -> Optional.ofNullable(saved.get()));
    }

    @Test
    void fullRefundWhenAmountEmpty() {
        when(refunds.findFirstByOrderIdAndStatusNotIn(any(), anyCollection())).thenReturn(Optional.empty());
        wireSave();
        RefundRequest r = svc.refundBySupport(UUID.randomUUID(), UUID.randomUUID(), null, 150_000L,
                null, "Бокс не выдали", false, UUID.randomUUID(), "ADMIN");
        assertEquals(RefundStatus.APPROVED, r.getStatus());
        assertEquals(RefundDecisionType.FULL, r.getDecisionType());
        assertEquals(150_000L, r.getApprovedAmountCents());
        assertEquals("SUPPORT_INITIATED", r.getReason());
    }

    @Test
    void partialRefundBelowTotal() {
        when(refunds.findFirstByOrderIdAndStatusNotIn(any(), anyCollection())).thenReturn(Optional.empty());
        wireSave();
        RefundRequest r = svc.refundBySupport(UUID.randomUUID(), UUID.randomUUID(), null, 150_000L,
                50_000L, null, false, UUID.randomUUID(), "ADMIN");
        assertEquals(RefundDecisionType.PARTIAL, r.getDecisionType());
        assertEquals(50_000L, r.getApprovedAmountCents());
    }

    @Test
    void amountAboveTotalIsRejected() {
        assertThrows(FoodSaveException.class, () -> svc.refundBySupport(UUID.randomUUID(),
                UUID.randomUUID(), null, 150_000L, 200_000L, null, false, UUID.randomUUID(), "ADMIN"));
    }

    @Test
    void decidesExistingOpenCustomerRequest() {
        RefundRequest existing = new RefundRequest(UUID.randomUUID(), UUID.randomUUID(), null,
                150_000L, "STALE", "испорчено", null, null);
        when(refunds.findFirstByOrderIdAndStatusNotIn(any(), anyCollection())).thenReturn(Optional.of(existing));
        when(refunds.findById(existing.getId())).thenReturn(Optional.of(existing));
        RefundRequest r = svc.refundBySupport(existing.getUserId(), existing.getOrderId(), null, 150_000L,
                null, null, false, UUID.randomUUID(), "ADMIN");
        assertSame(existing, r);
        assertEquals(RefundStatus.APPROVED, r.getStatus());
    }

    @Test
    void alreadyApprovedIsConflict() {
        RefundRequest existing = new RefundRequest(UUID.randomUUID(), UUID.randomUUID(), null,
                150_000L, "STALE", null, null, null);
        existing.decide(RefundDecisionType.FULL, null, false, "ok", false, UUID.randomUUID());
        when(refunds.findFirstByOrderIdAndStatusNotIn(any(), anyCollection())).thenReturn(Optional.of(existing));
        assertThrows(ConflictException.class, () -> svc.refundBySupport(existing.getUserId(),
                existing.getOrderId(), null, 150_000L, null, null, false, UUID.randomUUID(), "ADMIN"));
    }
}
