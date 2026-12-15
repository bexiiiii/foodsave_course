package kz.foodsave.analyticsservice.application;

import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalyticsWindowTest {

    @Test
    void noDatesFallsBackToOldParams() {
        assertNull(AnalyticsWindow.ofDates(null, null));
        assertNull(AnalyticsWindow.ofDates("", " "));
        AnalyticsWindow w = AnalyticsWindow.resolve(null, null, 7);
        assertFalse(w.dated());
        assertEquals(7, w.days());
    }

    @Test
    void datesAreInclusiveAlmatyDays() {
        AnalyticsWindow w = AnalyticsWindow.ofDates("2026-10-12", "2026-10-25");
        assertTrue(w.dated());
        assertEquals(14, w.days());
        // Полночь 12 окт по Алматы (UTC+5) и полночь после 25 окт.
        assertEquals(Instant.parse("2026-10-11T19:00:00Z"), w.from());
        assertEquals(Instant.parse("2026-10-25T19:00:00Z"), w.to());
        assertEquals(LocalDate.of(2026, 10, 12), w.firstDay());
        assertEquals(LocalDate.of(2026, 10, 25), w.lastDay());
    }

    @Test
    void singleDayWindow() {
        AnalyticsWindow w = AnalyticsWindow.ofDates("2026-10-29", "2026-10-29");
        assertEquals(1, w.days());
        assertEquals(Instant.parse("2026-10-28T19:00:00Z"), w.from());
        assertEquals(Instant.parse("2026-10-29T19:00:00Z"), w.to());
    }

    @Test
    void previousIsSameLengthRightBeforeFrom() {
        AnalyticsWindow prev = AnalyticsWindow.ofDates("2026-10-12", "2026-10-25").previous();
        assertEquals(LocalDate.of(2026, 9, 28), prev.firstDay());
        assertEquals(LocalDate.of(2026, 10, 11), prev.lastDay());
        assertEquals(Instant.parse("2026-10-11T19:00:00Z"), prev.to());
        assertEquals(14, prev.days());
    }

    @Test
    void rollingPreviousEndsWhereCurrentStarts() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-29T10:00:00Z"), ZoneOffset.UTC);
        AnalyticsWindow w = AnalyticsWindow.ofPeriod("7d", clock);
        assertEquals(Instant.parse("2026-10-22T10:00:00Z"), w.from());
        assertEquals(Instant.parse("2026-10-29T10:00:00Z"), w.to());
        AnalyticsWindow prev = w.previous();
        assertEquals(Instant.parse("2026-10-15T10:00:00Z"), prev.from());
        assertEquals(w.from(), prev.to());
        assertEquals(30, AnalyticsWindow.ofPeriod("bogus", clock).days());
    }

    @Test
    void rejectsFromAfterTo() {
        var e = assertThrows(FoodSaveException.class, () -> AnalyticsWindow.ofDates("2026-10-25", "2026-10-12"));
        assertEquals("VALIDATION_ERROR", e.getCode());
    }

    @Test
    void rejectsMoreThan366Days() {
        assertEquals(366, AnalyticsWindow.ofDates("2025-10-29", "2026-10-29").days());
        var e = assertThrows(FoodSaveException.class, () -> AnalyticsWindow.ofDates("2025-10-28", "2026-10-29"));
        assertEquals("VALIDATION_ERROR", e.getCode());
    }

    @Test
    void rejectsBadFormatAndHalfRange() {
        assertEquals("VALIDATION_ERROR",
                assertThrows(FoodSaveException.class, () -> AnalyticsWindow.ofDates("12.10.2026", "2026-10-25")).getCode());
        assertEquals("VALIDATION_ERROR",
                assertThrows(FoodSaveException.class, () -> AnalyticsWindow.ofDates("2026-10-12", null)).getCode());
    }
}
