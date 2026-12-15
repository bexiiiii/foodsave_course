package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.OrderFactRepository;
import kz.foodsave.analyticsservice.domain.QualityCounts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Partner Success Center — Quality Score (screen 120). */
@Service
public class QualityScoreService {

    private final OrderFactRepository facts;

    public QualityScoreService(OrderFactRepository facts) {
        this.facts = facts;
    }

    public record Score(UUID partnerId, long total, long completed, long cancelled,
                        double completionRate, double cancellationRate, int score, String band) {}

    /**
     * Marketplace SLA: two non-overlapping completed weeks. Exposure is restricted
     * only after the partner exceeds the critical cancellation threshold twice.
     */
    public record ExposurePolicy(UUID partnerId,
                                 long currentWeekOrders,
                                 long currentWeekCancelled,
                                 double currentWeekCancellationRate,
                                 String currentWeekBand,
                                 long previousWeekOrders,
                                 long previousWeekCancelled,
                                 double previousWeekCancellationRate,
                                 String previousWeekBand,
                                 boolean restrictExposure) {}

    /** Чистый расчёт — вынесен для тестов. */
    public static Score compute(QualityCounts c) {
        long total = c.total();
        if (total == 0) {
            return new Score(c.partnerId(), 0, 0, 0, 0, 0, 0, "GRAY");
        }
        double completion = (double) c.completed() / total;
        double cancellation = (double) c.cancelled() / total;
        int score = (int) Math.round(70 * completion + 30 * (1 - cancellation));
        score = Math.max(0, Math.min(100, score));
        String band = score >= 80 ? "GREEN" : score >= 60 ? "YELLOW" : "RED";
        return new Score(c.partnerId(), total, c.completed(), c.cancelled(),
                completion, cancellation, score, band);
    }

    @Transactional(readOnly = true)
    public Score forPartner(UUID partnerId, int days) {
        return forPartner(partnerId, AnalyticsWindow.lastDays(days));
    }

    /** Quality Score партнёра за окно [from, to) — последние N дней или выбранные даты. */
    @Transactional(readOnly = true)
    public Score forPartner(UUID partnerId, AnalyticsWindow w) {
        QualityCounts c = facts.qualityCountsBetween(partnerId, w.from(), w.to());
        if (c == null) c = new QualityCounts(partnerId, 0, 0, 0);
        return compute(c);
    }

    @Transactional(readOnly = true)
    public List<Score> ranking(int days) {
        return ranking(AnalyticsWindow.lastDays(days));
    }

    /** Все партнёры, отсортированы по score возрастанию (худшие сверху — для Success-команды). */
    @Transactional(readOnly = true)
    public List<Score> ranking(AnalyticsWindow w) {
        return facts.qualityCountsAllBetween(w.from(), w.to()).stream()
                .map(QualityScoreService::compute)
                .sorted(Comparator.comparingInt(Score::score))
                .toList();
    }

    @Transactional(readOnly = true)
    public ExposurePolicy exposurePolicy(UUID partnerId) {
        Instant now = Instant.now();
        Instant currentStart = now.minus(7, ChronoUnit.DAYS);
        Instant previousStart = now.minus(14, ChronoUnit.DAYS);
        QualityCounts current = facts.qualityCountsBetween(partnerId, currentStart, now);
        QualityCounts previous = facts.qualityCountsBetween(partnerId, previousStart, currentStart);
        if (current == null) current = new QualityCounts(partnerId, 0, 0, 0);
        if (previous == null) previous = new QualityCounts(partnerId, 0, 0, 0);
        return exposurePolicy(current, previous);
    }

    /** Snapshot used by asynchronous delivery consumers (search and pushes). */
    @Transactional(readOnly = true)
    public List<ExposurePolicy> exposurePolicies() {
        return facts.partnerIdsWithOrdersSince(Instant.now().minus(14, ChronoUnit.DAYS)).stream()
                .map(this::exposurePolicy)
                .toList();
    }

    /** Pure policy calculation for scheduled enforcement and unit tests. */
    public static ExposurePolicy exposurePolicy(QualityCounts current, QualityCounts previous) {
        double currentRate = cancellationRate(current);
        double previousRate = cancellationRate(previous);
        String currentBand = cancellationBand(current.total(), currentRate);
        String previousBand = cancellationBand(previous.total(), previousRate);
        return new ExposurePolicy(
                current.partnerId(), current.total(), current.cancelled(), currentRate, currentBand,
                previous.total(), previous.cancelled(), previousRate, previousBand,
                "CRITICAL".equals(currentBand) && "CRITICAL".equals(previousBand));
    }

    private static double cancellationRate(QualityCounts counts) {
        return counts.total() == 0 ? 0 : (double) counts.cancelled() / counts.total();
    }

    private static String cancellationBand(long total, double rate) {
        if (total == 0) return "NO_DATA";
        if (rate < 0.15) return "GOOD";
        if (rate < 0.20) return "ACCEPTABLE";
        if (rate < 0.30) return "PROBLEM";
        return "CRITICAL";
    }
}
