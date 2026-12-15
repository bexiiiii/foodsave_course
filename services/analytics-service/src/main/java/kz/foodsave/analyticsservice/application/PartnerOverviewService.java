package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.PartnerOverview;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Экран «Аналитика» кабинета партнёра одним запросом: KPI окна и предыдущего окна для
 * сравнения, дневной ряд, часы заказов и выдачи, новые и вернувшиеся покупатели.
 */
@Service
public class PartnerOverviewService {

    private final PartnerOverviewRepository repo;
    private final Clock clock = Clock.systemUTC();

    public PartnerOverviewService(PartnerOverviewRepository repo) {
        this.repo = repo;
    }

    /**
     * Окно: from/to (YYYY-MM-DD, включительно) или последние N календарных дней по
     * period (7d/30d/90d…), включая сегодня. Календарные дни дают ровный ряд и честное
     * предыдущее окно той же длины.
     */
    public AnalyticsWindow window(String from, String to, String period) {
        AnalyticsWindow dated = AnalyticsWindow.ofDates(from, to);
        if (dated != null) return dated;
        LocalDate today = LocalDate.now(clock.withZone(AnalyticsWindow.KZ));
        int days = AnalyticsWindow.periodDays(period);
        return AnalyticsWindow.ofDays(today.minusDays(days - 1L), today);
    }

    @Transactional(readOnly = true)
    public PartnerOverview overview(UUID partnerId, AnalyticsWindow w, ZoneId zone, boolean withMoney) {
        AnalyticsWindow prev = w.previous();
        String tz = zone.getId();
        var current = repo.totals(partnerId, w.from(), w.to());
        var previous = repo.totals(partnerId, prev.from(), prev.to());
        var daily = repo.daily(partnerId, w.from(), w.to(), w.firstDay(), w.lastDay(), tz);
        if (!withMoney) {
            current = current.withoutMoney();
            previous = previous.withoutMoney();
            daily = daily.stream().map(PartnerOverview.Day::withoutMoney).toList();
        }
        return new PartnerOverview(w.firstDay(), w.lastDay(), tz, current, previous, daily,
                repo.orderHeatmap(partnerId, w.from(), w.to(), tz),
                repo.pickupHeatmap(partnerId, w.from(), w.to(), tz),
                repo.customers(partnerId, w.from(), w.to()));
    }
}
