package kz.foodsave.paymentservice.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReconEntryTest {

    @Test
    void diffComputedFromAmounts() {
        ReconEntry e = new ReconEntry(UUID.randomUUID(), UUID.randomUUID(), "PX-1",
                new BigDecimal("100.00"), new BigDecimal("90.00"), ReconEntry.Status.NEED_REVIEW);
        assertEquals(new BigDecimal("10.00"), e.getDiff());
        assertEquals("NEED_REVIEW", e.getStatus());
    }

    @Test
    void unmatchedHasNullDiff() {
        ReconEntry e = new ReconEntry(UUID.randomUUID(), null, "PX-2",
                null, new BigDecimal("50.00"), ReconEntry.Status.UNMATCHED);
        assertNull(e.getDiff());
    }

    @Test
    void manualLinkMatchesAndSetsAmount() {
        ReconEntry e = new ReconEntry(UUID.randomUUID(), null, "PX-3",
                null, new BigDecimal("75.00"), ReconEntry.Status.UNMATCHED);
        UUID internal = UUID.randomUUID();
        e.manualLink(internal, new BigDecimal("75.00"), UUID.randomUUID());
        assertEquals("MATCHED_MANUAL", e.getStatus());
        assertEquals(new BigDecimal("0.00"), e.getDiff());
    }

    @Test
    void resolveSetsStatus() {
        ReconEntry e = new ReconEntry(UUID.randomUUID(), null, "PX-4",
                null, new BigDecimal("10.00"), ReconEntry.Status.UNMATCHED);
        e.resolve("known provider delay", UUID.randomUUID());
        assertEquals("RESOLVED", e.getStatus());
        assertEquals("known provider delay", e.getComment());
    }
}
