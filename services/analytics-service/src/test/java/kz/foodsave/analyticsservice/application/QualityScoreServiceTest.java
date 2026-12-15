package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.QualityCounts;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QualityScoreServiceTest {

    @Test
    void exposureIsRestrictedAfterTwoCriticalWeeks() {
        UUID partnerId = UUID.randomUUID();
        var policy = QualityScoreService.exposurePolicy(
                new QualityCounts(partnerId, 10, 6, 4),
                new QualityCounts(partnerId, 10, 7, 3));

        assertEquals("CRITICAL", policy.currentWeekBand());
        assertEquals("CRITICAL", policy.previousWeekBand());
        assertEquals(true, policy.restrictExposure());
    }

    @Test
    void exposureIsNotRestrictedForOneBadWeekOrMissingData() {
        UUID partnerId = UUID.randomUUID();
        var policy = QualityScoreService.exposurePolicy(
                new QualityCounts(partnerId, 10, 6, 4),
                new QualityCounts(partnerId, 0, 0, 0));

        assertEquals("CRITICAL", policy.currentWeekBand());
        assertEquals("NO_DATA", policy.previousWeekBand());
        assertEquals(false, policy.restrictExposure());
    }

    @Test
    void perfectPartnerScoresHigh() {
        var s = QualityScoreService.compute(new QualityCounts(UUID.randomUUID(), 100, 100, 0));
        assertEquals(100, s.score());
        assertEquals("GREEN", s.band());
    }

    @Test
    void allCancelledScoresLow() {
        var s = QualityScoreService.compute(new QualityCounts(UUID.randomUUID(), 100, 0, 100));
        assertEquals(0, s.score());
        assertEquals("RED", s.band());
    }

    @Test
    void noOrdersIsGray() {
        var s = QualityScoreService.compute(new QualityCounts(UUID.randomUUID(), 0, 0, 0));
        assertEquals("GRAY", s.band());
    }

    @Test
    void missingAggregateValuesAreTreatedAsZero() {
        var counts = new QualityCounts(UUID.randomUUID(), 0L, null, null);

        assertEquals(0, counts.completed());
        assertEquals(0, counts.cancelled());
        assertEquals("GRAY", QualityScoreService.compute(counts).band());
    }

    @Test
    void mixedYieldsMidBand() {
        // 80 completed, 10 cancelled of 100 → 70*0.8 + 30*0.9 = 56+27 = 83 → GREEN
        var s = QualityScoreService.compute(new QualityCounts(UUID.randomUUID(), 100, 80, 10));
        assertEquals(83, s.score());
    }

    /** Ranking за выбранные даты берёт окно [полночь from, полночь после to) по Алматы. */
    @Test
    void rankingForDateRangeQueriesClosedWindow() {
        var facts = org.mockito.Mockito.mock(kz.foodsave.analyticsservice.domain.OrderFactRepository.class);
        AnalyticsWindow w = AnalyticsWindow.ofDates("2026-10-12", "2026-10-25");
        UUID good = UUID.randomUUID();
        UUID bad = UUID.randomUUID();
        org.mockito.Mockito.when(facts.qualityCountsAllBetween(w.from(), w.to())).thenReturn(java.util.List.of(
                new QualityCounts(good, 10, 10, 0), new QualityCounts(bad, 10, 2, 8)));

        var ranking = new QualityScoreService(facts).ranking(w);

        assertEquals(bad, ranking.get(0).partnerId());
        assertEquals(good, ranking.get(1).partnerId());
    }
}
