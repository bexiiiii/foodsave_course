package kz.foodsave.analyticsservice.domain.bi;

import java.time.Instant;
import java.util.List;

/** Read-проекции для Admin BI (cohort / retention / funnel / LTV / unit-economics). */
public final class BiProjections {

    private BiProjections() {}

    /** Ячейка когортной матрицы: когорта (месяц первого заказа) × смещение в месяцах. */
    public record CohortCell(Instant cohortMonth, int monthOffset, long users) {}

    /** Кривая удержания: размер когорты + вернувшиеся в пределах D1..D90. */
    public record RetentionCurve(
            long cohortSize, long d1, long d7, long d14, long d30, long d60, long d90) {}

    /** Шаг воронки заказов (по статусам). */
    public record FunnelSteps(long created, long confirmed, long ready, long completed) {}

    /** Строка LTV по когорте. */
    public record LtvRow(Instant cohortMonth, long customers, double revenue, double ltv) {}

    /** Сводка unit-экономики за период. */
    public record UnitEconomics(
            long orders, long customers, double gmv, double platformRevenue,
            double partnerPayout, double aov, double repeatRate) {}

    /** Обёртка для матрицы. */
    public record CohortMatrix(List<CohortCell> cells) {}

    /** Дневная точка ряда (для forecasting). */
    public record DailyPoint(java.time.LocalDate day, long orders, double gmv) {}

    /** Прогноз: исторический ряд + прогнозные точки (moving-average baseline). */
    public record Forecast(List<DailyPoint> history, List<ForecastPoint> forecast) {}

    public record ForecastPoint(java.time.LocalDate day, double predictedOrders) {}

    /** Ликвидность маркетплейса: создано боксов vs продано + sell-through. */
    public record MarketplaceLiquidity(long boxesCreated, long boxesSold, double sellThroughPct) {}

    /** Финансовая сводка платформы за период (из order_facts). */
    public record FinanceSummary(double gmv, double platformRevenue, double partnerRevenue,
                                 double refundAmount, double netRevenue, long orders) {}

    /** Финансы по партнёру (Partner Financial Analytics, screen 89). */
    public record PartnerFinancialRow(java.util.UUID partnerId, double gmv, long orders,
                                      double partnerRevenue, double commissionPaid,
                                      double refundAmount, double refundRatePct) {}

    /**
     * Product Analytics (screen 95): DAU/WAU/MAU + stickiness.
     *
     * <p>Одно определение на всю админку: DAU — уникальные вошедшие пользователи,
     * открывавшие приложение за календарный день по Астане (сегодня — с полуночи
     * до текущего момента), WAU и MAU — за 7 и 30 календарных дней, включая сегодня.
     * {@code dauYesterday} — последний полный день: сегодняшнее число утром мало,
     * и без вчерашнего его не с чем сравнить. Stickiness — вчерашний DAU к MAU.</p>
     */
    public record ProductMetrics(long dau, long wau, long mau, double stickyPct, long dauYesterday) {}

    /**
     * Один экран для фаундера: то, что раньше было раскидано по десятку
     * вкладок BI. Каждое число — то, что он спрашивает в первую очередь
     * («сколько продали сегодня», «сколько отменили», «кто в топе»).
     */
    public record CeoDashboard(
            long purchasesToday, double gmvToday,
            long ordersPeriod, double gmvPeriod, double commissionPeriod, double avgBasket,
            long newBuyers, long returningBuyers, long activePartners,
            double cancellationRatePct, double purchasesPerActiveUser,
            List<TopPartner> topPartners) {}

    public record TopPartner(java.util.UUID partnerId, double gmv, long orders) {}

    /** Шаг воронки из client_events (screen 98). */
    public record FunnelStep(String step, long users) {}

    /** Тип события мобильного приложения за период: сколько раз и сколько разных людей. */
    public record EventTypeRow(String type, long events, long users) {}

    /** События за один день (Алматы). */
    public record EventDay(java.time.LocalDate day, long events, long users) {}

    /**
     * Сводка client_events за период. users — уникальные люди: user_id, а до входа — anonymous_id.
     * daily — по всем событиям или только по {@code type}, если он задан.
     */
    public record ClientEvents(long events, long users, List<EventTypeRow> types, List<EventDay> daily) {}

    /** Marketing Attribution (screen 108): по источникам. */
    public record AttributionRow(String source, long users, long purchasers, double conversionPct) {}
}
