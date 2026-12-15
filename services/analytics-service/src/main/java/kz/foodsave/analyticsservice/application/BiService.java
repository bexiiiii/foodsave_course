package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.bi.BiProjections.CohortCell;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.CohortMatrix;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelSteps;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.LtvRow;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.RetentionCurve;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.UnitEconomics;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class BiService {

    private final BiRepository bi;

    public BiService(BiRepository bi) {
        this.bi = bi;
    }

    private static final java.time.ZoneId KZ = AnalyticsWindow.KZ;

    /** Скользящее окно старого days=N: 0 и меньше — 90 дней, не больше трёх лет. */
    public static AnalyticsWindow window(int days) {
        int d = days <= 0 ? 90 : Math.min(days, 1095);
        return AnalyticsWindow.lastDays(d);
    }

    /** Окно запроса: from/to (даты Алматы включительно), если переданы, иначе days=N. */
    public static AnalyticsWindow window(String from, String to, int days) {
        AnalyticsWindow w = AnalyticsWindow.ofDates(from, to);
        return w != null ? w : window(days);
    }

    /**
     * Когорты помесячные: для календарного окна берём месяц, в который попал
     * первый день, иначе «12–25 октября» не включило бы октябрьскую когорту.
     */
    private static Instant cohortFrom(AnalyticsWindow w) {
        return w.dated() ? w.firstDay().withDayOfMonth(1).atStartOfDay(KZ).toInstant() : w.from();
    }

    /**
     * Один экран для фаундера: purchases today, GMV, комиссия, средний чек,
     * новые/вернувшиеся, активные партнёры, отмены, топ-5 по GMV.
     *
     * @param partnerId сузить до одного заведения — null для всей платформы
     */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard ceoDashboard(AnalyticsWindow w, java.util.UUID partnerId) {
        Instant todayStart = java.time.LocalDate.now(KZ).atStartOfDay(KZ).toInstant();
        // Скользящее окно открыто до текущего момента (как было), календарное — закрыто справа.
        return bi.ceoDashboard(todayStart, w.from(), w.dated() ? w.to() : null, partnerId);
    }

    public CohortMatrix cohort(AnalyticsWindow w) {
        List<CohortCell> cells = bi.cohortMatrix(cohortFrom(w), w.to());
        return new CohortMatrix(cells);
    }

    public RetentionCurve retention(AnalyticsWindow w) {
        return bi.retentionCurve(w.from(), w.to());
    }

    public FunnelSteps funnel(AnalyticsWindow w) {
        return bi.funnel(w.from(), w.to());
    }

    public List<LtvRow> ltv(AnalyticsWindow w) {
        return bi.ltvByCohort(cohortFrom(w), w.to());
    }

    public UnitEconomics unitEconomics(AnalyticsWindow w) {
        return bi.unitEconomics(w.from(), w.to());
    }

    public kz.foodsave.analyticsservice.domain.bi.BiProjections.MarketplaceLiquidity marketplace(AnalyticsWindow w) {
        return bi.marketplaceLiquidity(w.from(), w.to());
    }

    public kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary financeSummary(AnalyticsWindow w) {
        return bi.financeSummaryBetween(w.from(), w.to());
    }

    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.PartnerFinancialRow> partnerFinancials(AnalyticsWindow w) {
        return bi.partnerFinancials(w.from(), w.to());
    }

    public kz.foodsave.analyticsservice.domain.bi.BiProjections.ProductMetrics productMetrics() {
        return bi.productMetrics();
    }

    /** По точке на каждый день окна (дни Алматы). */
    public java.util.List<BiRepository.CashFlowPoint> cashFlow(AnalyticsWindow w) {
        return bi.cashFlowDaily(w);
    }

    /** Сводка + предыдущий период той же длины (дельты ▲/▼ на KPI). */
    public record ComparedSummary(
            kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary current,
            kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary previous) {}

    /**
     * Текущее окно и окно той же длины непосредственно перед ним:
     * для 12–25 окт это 28 сен – 11 окт.
     */
    public ComparedSummary financeSummaryCompared(AnalyticsWindow w) {
        AnalyticsWindow prev = w.previous();
        return new ComparedSummary(
                bi.financeSummaryBetween(w.from(), w.to()),
                bi.financeSummaryBetween(prev.from(), prev.to()));
    }

    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelStep> clientFunnel(AnalyticsWindow w) {
        return bi.clientFunnel(w.from(), w.to());
    }

    public kz.foodsave.analyticsservice.domain.bi.BiProjections.ClientEvents clientEvents(AnalyticsWindow w, String type) {
        return bi.clientEvents(w.from(), w.to(), type);
    }

    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.AttributionRow> attribution(AnalyticsWindow w) {
        return bi.attribution(w.from(), w.to());
    }

    /**
     * Прогноз заказов по дням: история за окно (по точке на день Алматы) +
     * MA-прогноз на horizon дней после последнего дня истории.
     */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.Forecast forecast(AnalyticsWindow w, int horizon) {
        var history = bi.dailySeries(w);
        List<Long> series = history.stream()
                .map(kz.foodsave.analyticsservice.domain.bi.BiProjections.DailyPoint::orders).toList();
        int window = Math.min(7, Math.max(1, series.size()));
        int h = horizon <= 0 ? 7 : Math.min(horizon, 90);
        double[] pred = Forecaster.movingAverageForecast(series, window, h);

        java.time.LocalDate last = history.isEmpty()
                ? java.time.LocalDate.now(KZ) : history.get(history.size() - 1).day();
        var fc = new java.util.ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.ForecastPoint>(h);
        for (int i = 0; i < h; i++) {
            fc.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.ForecastPoint(
                    last.plusDays(i + 1L), pred[i]));
        }
        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.Forecast(history, fc);
    }
}
