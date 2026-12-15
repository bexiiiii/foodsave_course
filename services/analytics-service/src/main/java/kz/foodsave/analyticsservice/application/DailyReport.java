package kz.foodsave.analyticsservice.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Цифры ежедневного отчёта команде за один день (Asia/Almaty) — как «daily summary»
 * у Stripe. Сравнение — с тем же днём недели неделей раньше: вторник с вторником,
 * иначе будни и выходные дают ложные ▲▼.
 *
 * @param date        отчётный день
 * @param compareDate тот же день недели неделей раньше
 */
public record DailyReport(
        LocalDate date,
        LocalDate compareDate,
        Metric orders,
        Metric gmv,
        Metric platformRevenue,
        Metric avgBasket,
        long cancellations,
        double cancellationSharePct,
        long noShows,
        double noShowSharePct,
        long newBuyers,
        long activePartners,
        List<PartnerLine> topPartners,
        List<PartnerProblem> problemPartners,
        int problemThreshold,
        Queue queue,
        String dashboardUrl
) {

    /**
     * @param changePct изменение к сравниваемому дню в %; null — неделю назад был 0, сравнивать не с чем
     */
    public record Metric(double value, double previous, Double changePct) {
        public static Metric of(double value, double previous) {
            Double change = previous == 0 ? null : (value - previous) / previous * 100.0;
            return new Metric(value, previous, change);
        }
    }

    public record PartnerLine(UUID partnerId, String name, double gmv, long orders) {}

    public record PartnerProblem(UUID partnerId, String name, long cancellations, long noShows) {
        public long total() { return cancellations + noShows; }
    }

    /** Открытые очереди админки на момент сборки отчёта (те же счётчики, что на дашборде). */
    public record Queue(long partnersToModerate, long payoutsToApprove, long disputes,
                        long reviewsToModerate, long securityAlerts, long criticalAlerts) {
        public static Queue empty() { return new Queue(0, 0, 0, 0, 0, 0); }
    }
}
