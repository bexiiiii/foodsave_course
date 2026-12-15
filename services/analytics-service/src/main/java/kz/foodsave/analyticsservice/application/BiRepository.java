package kz.foodsave.analyticsservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.CohortCell;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelSteps;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.LtvRow;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.RetentionCurve;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.UnitEconomics;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Native-SQL аналитика поверх analytics.order_facts. CTE/window-функции не выражаются
 * в JPQL, поэтому используем нативные запросы. Все суммы — по завершённым/активным заказам.
 */
@Repository
public class BiRepository {

    private static final String ACTIVE = "('CONFIRMED','READY','COMPLETED')";

    @PersistenceContext
    private EntityManager em;

    /** Когортная матрица: помесячные когорты × смещение в месяцах → distinct users. */
    @SuppressWarnings("unchecked")
    public List<CohortCell> cohortMatrix(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                WITH firsts AS (
                    SELECT customer_id, date_trunc('month', MIN(created_at)) AS cohort_month
                    FROM analytics.order_facts
                    WHERE status IN """ + ACTIVE + """
                    GROUP BY customer_id
                ),
                activity AS (
                    SELECT o.customer_id, f.cohort_month,
                        (EXTRACT(YEAR  FROM age(date_trunc('month', o.created_at), f.cohort_month)) * 12
                       + EXTRACT(MONTH FROM age(date_trunc('month', o.created_at), f.cohort_month)))::int AS month_offset
                    FROM analytics.order_facts o
                    JOIN firsts f ON o.customer_id = f.customer_id
                    WHERE o.status IN """ + ACTIVE + """
                )
                SELECT cohort_month, month_offset, COUNT(DISTINCT customer_id) AS users
                FROM activity
                WHERE cohort_month >= :from AND cohort_month < :to
                GROUP BY cohort_month, month_offset
                ORDER BY cohort_month, month_offset
                """);
        bindWindow(q, from, to);
        List<Object[]> rows = q.getResultList();
        List<CohortCell> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new CohortCell(toInstant(r[0]), ((Number) r[1]).intValue(), ((Number) r[2]).longValue()));
        }
        return out;
    }

    /** Кривая удержания для когорты «первый заказ в [from, to)». */
    public RetentionCurve retentionCurve(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                WITH firsts AS (
                    SELECT customer_id, MIN(created_at) AS first_at
                    FROM analytics.order_facts
                    WHERE status IN %s
                    GROUP BY customer_id
                    HAVING MIN(created_at) >= :from AND MIN(created_at) < :to
                ),
                nexts AS (
                    SELECT f.customer_id, f.first_at,
                        (SELECT MIN(o2.created_at) FROM analytics.order_facts o2
                          WHERE o2.customer_id = f.customer_id
                            AND o2.created_at > f.first_at
                            AND o2.status IN %s) AS next_at
                    FROM firsts f
                )
                SELECT
                    COUNT(*) AS cohort,
                    COUNT(*) FILTER (WHERE next_at IS NOT NULL AND next_at <= first_at + INTERVAL '1 day')  AS d1,
                    COUNT(*) FILTER (WHERE next_at IS NOT NULL AND next_at <= first_at + INTERVAL '7 day')  AS d7,
                    COUNT(*) FILTER (WHERE next_at IS NOT NULL AND next_at <= first_at + INTERVAL '14 day') AS d14,
                    COUNT(*) FILTER (WHERE next_at IS NOT NULL AND next_at <= first_at + INTERVAL '30 day') AS d30,
                    COUNT(*) FILTER (WHERE next_at IS NOT NULL AND next_at <= first_at + INTERVAL '60 day') AS d60,
                    COUNT(*) FILTER (WHERE next_at IS NOT NULL AND next_at <= first_at + INTERVAL '90 day') AS d90
                FROM nexts
                """.formatted(ACTIVE, ACTIVE));
        bindWindow(q, from, to);
        Object[] r = (Object[]) q.getSingleResult();
        return new RetentionCurve(l(r[0]), l(r[1]), l(r[2]), l(r[3]), l(r[4]), l(r[5]), l(r[6]));
    }

    /** Воронка по статусам заказа за период. */
    public FunnelSteps funnel(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT
                    COUNT(*) AS created,
                    COUNT(*) FILTER (WHERE status IN ('CONFIRMED','READY','COMPLETED')) AS confirmed,
                    COUNT(*) FILTER (WHERE status IN ('READY','COMPLETED'))             AS ready,
                    COUNT(*) FILTER (WHERE status = 'COMPLETED')                        AS completed
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to
                """);
        bindWindow(q, from, to);
        Object[] r = (Object[]) q.getSingleResult();
        return new FunnelSteps(l(r[0]), l(r[1]), l(r[2]), l(r[3]));
    }

    /** LTV по помесячным когортам (lifetime-to-date). */
    @SuppressWarnings("unchecked")
    public List<LtvRow> ltvByCohort(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                WITH firsts AS (
                    SELECT customer_id, date_trunc('month', MIN(created_at)) AS cohort_month
                    FROM analytics.order_facts
                    WHERE status IN """ + ACTIVE + """
                    GROUP BY customer_id
                )
                SELECT f.cohort_month,
                       COUNT(DISTINCT f.customer_id) AS customers,
                       COALESCE(SUM(o.total_amount), 0) AS revenue,
                       COALESCE(SUM(o.total_amount), 0) / NULLIF(COUNT(DISTINCT f.customer_id), 0) AS ltv
                FROM firsts f
                JOIN analytics.order_facts o ON o.customer_id = f.customer_id AND o.status IN """ + ACTIVE + """
                WHERE f.cohort_month >= :from AND f.cohort_month < :to
                GROUP BY f.cohort_month
                ORDER BY f.cohort_month
                """);
        bindWindow(q, from, to);
        List<Object[]> rows = q.getResultList();
        List<LtvRow> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new LtvRow(toInstant(r[0]), l(r[1]), d(r[2]), d(r[3])));
        }
        return out;
    }

    /** Unit-экономика за период. */
    public UnitEconomics unitEconomics(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT
                    COUNT(*) AS orders,
                    COUNT(DISTINCT customer_id) AS customers,
                    COALESCE(SUM(total_amount), 0) AS gmv,
                    COALESCE(SUM(platform_amount), 0) AS platform_rev,
                    COALESCE(SUM(partner_amount), 0) AS partner_payout,
                    COALESCE(AVG(total_amount), 0) AS aov
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to AND status IN """ + ACTIVE + """
                """);
        bindWindow(q, from, to);
        Object[] r = (Object[]) q.getSingleResult();

        Query rq = em.createNativeQuery("""
                SELECT
                    COUNT(*) FILTER (WHERE cnt > 1) AS repeat_customers,
                    COUNT(*) AS total_customers
                FROM (
                    SELECT customer_id, COUNT(*) AS cnt
                    FROM analytics.order_facts
                    WHERE created_at >= :from AND created_at < :to AND status IN """ + ACTIVE + """
                    GROUP BY customer_id
                ) s
                """);
        bindWindow(rq, from, to);
        Object[] rr = (Object[]) rq.getSingleResult();
        long repeatCustomers = l(rr[0]);
        long totalCustomers = l(rr[1]);
        double repeatRate = totalCustomers == 0 ? 0.0 : (double) repeatCustomers / totalCustomers;

        return new UnitEconomics(l(r[0]), l(r[1]), d(r[2]), d(r[3]), d(r[4]), d(r[5]), repeatRate);
    }

    /**
     * Дневной ряд заказов/GMV за окно (для forecasting): дни по Алматы, по точке
     * на каждый день окна, включая дни без заказов — иначе скользящее среднее
     * считалось бы только по «живым» дням и завышало прогноз.
     */
    @SuppressWarnings("unchecked")
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.DailyPoint> dailySeries(AnalyticsWindow w) {
        Query q = em.createNativeQuery("""
                SELECT date_trunc('day', created_at AT TIME ZONE 'Asia/Almaty')::date AS d,
                       COUNT(*) AS orders,
                       COALESCE(SUM(total_amount), 0) AS gmv
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to AND status IN """ + ACTIVE + """
                GROUP BY 1
                ORDER BY 1
                """);
        bindWindow(q, w.from(), w.to());
        List<Object[]> rows = q.getResultList();
        java.util.Map<java.time.LocalDate, Object[]> byDay = new java.util.HashMap<>();
        for (Object[] r : rows) byDay.put(toLocalDate(r[0]), r);
        var out = new ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.DailyPoint>();
        for (java.time.LocalDate day = w.firstDay(); !day.isAfter(w.lastDay()); day = day.plusDays(1)) {
            Object[] r = byDay.get(day);
            out.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.DailyPoint(
                    day, r == null ? 0L : l(r[1]), r == null ? 0.0 : d(r[2])));
        }
        return out;
    }

    /** Ликвидность: создано боксов (box_listings) vs продано (order_facts) за период. */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.MarketplaceLiquidity marketplaceLiquidity(
            Instant from, Instant to) {
        Query cq = em.createNativeQuery("""
                SELECT COALESCE(SUM(quantity), 0) FROM analytics.box_listings
                WHERE created_at >= :from AND created_at < :to
                """);
        bindWindow(cq, from, to);
        long created = l(cq.getSingleResult());

        Query sq = em.createNativeQuery("""
                SELECT COALESCE(SUM(quantity), 0) FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to AND status IN """ + ACTIVE + """
                """);
        bindWindow(sq, from, to);
        long sold = l(sq.getSingleResult());

        double pct = created == 0 ? 0.0 : (double) sold / created * 100.0;
        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.MarketplaceLiquidity(created, sold, pct);
    }

    /** Финансовая сводка платформы за период (screen 86/88/94). */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary financeSummary(Instant from) {
        Query q = em.createNativeQuery("""
                SELECT
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN total_amount ELSE 0 END),0),
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN platform_amount ELSE 0 END),0),
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN partner_amount ELSE 0 END),0),
                  COALESCE(SUM(CASE WHEN status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED','REFUNDED') THEN total_amount ELSE 0 END),0),
                  COUNT(CASE WHEN status IN %1$s THEN 1 END)
                FROM analytics.order_facts WHERE created_at >= :from
                """.formatted(ACTIVE));
        q.setParameter("from", from);
        Object[] r = (Object[]) q.getSingleResult();
        double gmv = d(r[0]), platformRev = d(r[1]), partnerRev = d(r[2]), refund = d(r[3]);
        long orders = l(r[4]);
        double net = platformRev - refund;
        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary(
                gmv, platformRev, partnerRev, refund, net, orders);
    }

    /** Финансы по партнёрам (screen 89). */
    @SuppressWarnings("unchecked")
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.PartnerFinancialRow> partnerFinancials(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT partner_id,
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN total_amount ELSE 0 END),0) gmv,
                  COUNT(CASE WHEN status IN %1$s THEN 1 END) orders,
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN partner_amount ELSE 0 END),0) partner_rev,
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN platform_amount ELSE 0 END),0) commission,
                  COALESCE(SUM(CASE WHEN status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED','REFUNDED') THEN total_amount ELSE 0 END),0) refund,
                  COUNT(*) total_all
                FROM analytics.order_facts WHERE created_at >= :from AND created_at < :to
                GROUP BY partner_id
                """.formatted(ACTIVE));
        bindWindow(q, from, to);
        java.util.List<Object[]> rows = q.getResultList();
        var out = new ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.PartnerFinancialRow>(rows.size());
        for (Object[] r : rows) {
            java.util.UUID pid = (r[0] instanceof java.util.UUID u) ? u : java.util.UUID.fromString(r[0].toString());
            long orders = l(r[2]);
            long totalAll = l(r[6]);
            double refund = d(r[5]);
            double refundRate = totalAll == 0 ? 0.0 : (double) (totalAll - orders) / totalAll * 100.0;
            out.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.PartnerFinancialRow(
                    pid, d(r[1]), orders, d(r[3]), d(r[4]), refund, refundRate));
        }
        return out;
    }

    // ───────────────────── client_events (Product/Funnel/Attribution) ─────────────────────

    private long distinctUsers(Instant since, Instant until) {
        Query q = em.createNativeQuery("""
                SELECT COUNT(DISTINCT user_id) FROM analytics.client_events
                WHERE user_id IS NOT NULL AND occurred_at >= :since AND occurred_at < :until
                """);
        q.setParameter("since", since);
        q.setParameter("until", until);
        return l(q.getSingleResult());
    }

    private static final java.time.ZoneId PRODUCT_DAY_ZONE = java.time.ZoneId.of("Asia/Almaty");

    /** DAU/WAU/MAU + stickiness (screen 95). */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.ProductMetrics productMetrics() {
        // Календарные дни по Астане, а не «последние 24 часа»: так число совпадает с
        // «Установками» и с тем, что человек называет «сегодня» и «вчера».
        java.time.LocalDate today = java.time.LocalDate.now(PRODUCT_DAY_ZONE);
        Instant startOfToday = today.atStartOfDay(PRODUCT_DAY_ZONE).toInstant();
        Instant tomorrow = today.plusDays(1).atStartOfDay(PRODUCT_DAY_ZONE).toInstant();
        long dau = distinctUsers(startOfToday, tomorrow);
        long dauYesterday = distinctUsers(today.minusDays(1).atStartOfDay(PRODUCT_DAY_ZONE).toInstant(), startOfToday);
        long wau = distinctUsers(today.minusDays(6).atStartOfDay(PRODUCT_DAY_ZONE).toInstant(), tomorrow);
        long mau = distinctUsers(today.minusDays(29).atStartOfDay(PRODUCT_DAY_ZONE).toInstant(), tomorrow);
        double sticky = mau == 0 ? 0.0 : (double) dauYesterday / mau * 100.0;
        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.ProductMetrics(dau, wau, mau, sticky, dauYesterday);
    }

    /** Кто совершил событие: пользователь, а до входа — анонимный id устройства. */
    private static final String EVENT_IDENTITY = "COALESCE(user_id::text, anonymous_id)";

    /**
     * Шаги воронки и события, которые их засчитывают. Мобильное приложение шлёт OFFER_VIEWED,
     * ADD_TO_CART, BOOKING_CREATED; старые сборки — box_view, add_cart, purchase_success.
     */
    static final java.util.LinkedHashMap<String, List<String>> FUNNEL_STEPS = new java.util.LinkedHashMap<>();
    static {
        FUNNEL_STEPS.put("APP_OPEN", List.of("APP_OPEN", "APP_FIRST_OPEN", "SESSION_STARTED"));
        FUNNEL_STEPS.put("VIEW_BOX", List.of("OFFER_VIEWED", "VIEW_BOX", "OPEN_BOX", "BOX_VIEW", "BOX_CLICK"));
        FUNNEL_STEPS.put("ADD_CART", List.of("ADD_TO_CART", "ADD_CART"));
        FUNNEL_STEPS.put("CHECKOUT", List.of("CHECKOUT", "CHECKOUT_STARTED", "CHECKOUT_CONFIRMED"));
        FUNNEL_STEPS.put("PURCHASE", List.of("BOOKING_CREATED", "PURCHASE", "PURCHASE_SUCCESS"));
    }

    /** Воронка по client_events за период (screen 98): уникальные люди на каждом шаге. */
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelStep> clientFunnel(Instant from, Instant to) {
        var out = new ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelStep>(FUNNEL_STEPS.size());
        for (var step : FUNNEL_STEPS.entrySet()) {
            Query q = em.createNativeQuery("SELECT COUNT(DISTINCT " + EVENT_IDENTITY + ") FROM analytics.client_events"
                    + " WHERE UPPER(event_type) IN (:types) AND occurred_at >= :from AND occurred_at < :to");
            q.setParameter("types", step.getValue());
            bindWindow(q, from, to);
            out.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelStep(step.getKey(), l(q.getSingleResult())));
        }
        return out;
    }

    /**
     * Сводка client_events: по типам и по дням. Имена сводятся к верхнему регистру, чтобы
     * app_open старых сборок и APP_OPEN считались одним событием.
     */
    @SuppressWarnings("unchecked")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.ClientEvents clientEvents(Instant from, Instant to, String type) {
        Query totals = em.createNativeQuery("SELECT COUNT(*), COUNT(DISTINCT " + EVENT_IDENTITY + ") FROM analytics.client_events"
                + " WHERE occurred_at >= :from AND occurred_at < :to");
        bindWindow(totals, from, to);
        Object[] t = (Object[]) totals.getSingleResult();

        Query byType = em.createNativeQuery("SELECT UPPER(event_type), COUNT(*), COUNT(DISTINCT " + EVENT_IDENTITY + ")"
                + " FROM analytics.client_events WHERE occurred_at >= :from AND occurred_at < :to"
                + " GROUP BY 1 ORDER BY 2 DESC, 1");
        bindWindow(byType, from, to);
        var types = new ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.EventTypeRow>();
        for (Object[] r : (List<Object[]>) byType.getResultList()) {
            types.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.EventTypeRow((String) r[0], l(r[1]), l(r[2])));
        }

        boolean one = type != null && !type.isBlank();
        Query byDay = em.createNativeQuery("SELECT CAST(occurred_at AT TIME ZONE 'Asia/Almaty' AS date), COUNT(*), COUNT(DISTINCT "
                + EVENT_IDENTITY + ") FROM analytics.client_events WHERE occurred_at >= :from AND occurred_at < :to"
                + (one ? " AND UPPER(event_type) = :type" : "") + " GROUP BY 1 ORDER BY 1");
        bindWindow(byDay, from, to);
        if (one) byDay.setParameter("type", type.trim().toUpperCase(java.util.Locale.ROOT));
        var daily = new ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.EventDay>();
        for (Object[] r : (List<Object[]>) byDay.getResultList()) {
            daily.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.EventDay(toLocalDate(r[0]), l(r[1]), l(r[2])));
        }
        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.ClientEvents(l(t[0]), l(t[1]), types, daily);
    }


    /** Атрибуция по источникам (screen 108). */
    @SuppressWarnings("unchecked")
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.AttributionRow> attribution(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT source,
                       COUNT(DISTINCT user_id) users,
                       COUNT(DISTINCT CASE WHEN event_type = 'PURCHASE' THEN user_id END) purchasers
                FROM analytics.client_events
                WHERE source IS NOT NULL AND occurred_at >= :from AND occurred_at < :to
                GROUP BY source
                ORDER BY users DESC
                """);
        bindWindow(q, from, to);
        java.util.List<Object[]> rows = q.getResultList();
        var out = new ArrayList<kz.foodsave.analyticsservice.domain.bi.BiProjections.AttributionRow>(rows.size());
        for (Object[] r : rows) {
            long users = l(r[1]);
            long buyers = l(r[2]);
            double conv = users == 0 ? 0.0 : (double) buyers / users * 100.0;
            out.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.AttributionRow(
                    r[0] == null ? "unknown" : r[0].toString(), users, buyers, conv));
        }
        return out;
    }

    /**
     * Cash-flow по дням Алматы: приход (оплаченные заказы) / отток (отмены+возвраты) / net.
     * По точке на каждый день окна, дни без движения — нули.
     */
    @SuppressWarnings("unchecked")
    public java.util.List<CashFlowPoint> cashFlowDaily(AnalyticsWindow w) {
        Query q = em.createNativeQuery("""
                SELECT date_trunc('day', created_at AT TIME ZONE 'Asia/Almaty')::date AS d,
                       COALESCE(SUM(CASE WHEN status IN %1$s THEN total_amount ELSE 0 END),0) AS inflow,
                       COALESCE(SUM(CASE WHEN status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED','REFUNDED') THEN total_amount ELSE 0 END),0) AS outflow
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to
                GROUP BY 1 ORDER BY 1
                """.formatted(ACTIVE));
        bindWindow(q, w.from(), w.to());
        List<Object[]> rows = q.getResultList();
        java.util.Map<java.time.LocalDate, Object[]> byDay = new java.util.HashMap<>();
        for (Object[] r : rows) byDay.put(toLocalDate(r[0]), r);
        var out = new ArrayList<CashFlowPoint>();
        for (java.time.LocalDate day = w.firstDay(); !day.isAfter(w.lastDay()); day = day.plusDays(1)) {
            Object[] r = byDay.get(day);
            double in = r == null ? 0.0 : d(r[1]);
            double outv = r == null ? 0.0 : d(r[2]);
            out.add(new CashFlowPoint(day, in, outv, in - outv));
        }
        return out;
    }

    public record CashFlowPoint(java.time.LocalDate day, double inflow, double outflow, double net) {}

    /** Финансовая сводка за произвольный интервал [from, to). */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary financeSummaryBetween(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN total_amount ELSE 0 END),0),
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN platform_amount ELSE 0 END),0),
                  COALESCE(SUM(CASE WHEN status IN %1$s THEN partner_amount ELSE 0 END),0),
                  COALESCE(SUM(CASE WHEN status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED','REFUNDED') THEN total_amount ELSE 0 END),0),
                  COUNT(CASE WHEN status IN %1$s THEN 1 END)
                FROM analytics.order_facts WHERE created_at >= :from AND created_at < :to
                """.formatted(ACTIVE));
        q.setParameter("from", from);
        q.setParameter("to", to);
        Object[] r = (Object[]) q.getSingleResult();
        double gmv = d(r[0]), platformRev = d(r[1]), partnerRev = d(r[2]), refund = d(r[3]);
        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary(
                gmv, platformRev, partnerRev, refund, platformRev - refund, l(r[4]));
    }

    private static final String CANCELLED_ALL =
            "('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED')";

    /**
     * Один экран для фаундера вместо десятка вкладок: сегодня, период,
     * новые/вернувшиеся покупатели, активные партнёры, отмены, топ по GMV.
     *
     * @param partnerId сузить всё до одного заведения (фильтр «филиал») — null для всей платформы
     */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard ceoDashboard(
            Instant todayStart, Instant periodFrom, java.util.UUID partnerId) {
        return ceoDashboard(todayStart, periodFrom, null, partnerId);
    }

    /**
     * То же, но период закрыт справа: [periodFrom, periodTo). Нужен ежедневному
     * отчёту — «вчера» и «тот же день неделю назад» без хвоста до текущего момента.
     *
     * @param periodTo null — период открыт до текущего момента (как на экране CEO)
     */
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard ceoDashboard(
            Instant todayStart, Instant periodFrom, Instant periodTo, java.util.UUID partnerId) {
        // PostgreSQL cannot infer a type for `:partnerId IS NULL` in a native
        // query when Hibernate binds a null UUID. Omit the predicate entirely
        // for platform-wide dashboards and bind it only for a selected partner.
        String partnerFilter = partnerId == null ? "" : " AND partner_id = :partnerId";
        // Окно периода: правая граница только для закрытого периода (ежедневный отчёт).
        String windowFilter = partnerFilter + (periodTo == null ? "" : " AND created_at < :periodTo");
        Query today = em.createNativeQuery("""
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0)
                FROM analytics.order_facts
                WHERE created_at >= :todayStart AND status IN """ + ACTIVE + """
                """ + partnerFilter);
        today.setParameter("todayStart", todayStart);
        bindPartner(today, partnerId, null);
        Object[] t = (Object[]) today.getSingleResult();

        Query period = em.createNativeQuery("""
                SELECT
                    COUNT(*) FILTER (WHERE status IN %1$s) AS orders,
                    COALESCE(SUM(total_amount) FILTER (WHERE status IN %1$s), 0) AS gmv,
                    COALESCE(SUM(platform_amount) FILTER (WHERE status IN %1$s), 0) AS commission,
                    COALESCE(AVG(total_amount) FILTER (WHERE status IN %1$s), 0) AS avg_basket,
                    COUNT(*) FILTER (WHERE status IN %2$s) AS cancelled,
                    COUNT(DISTINCT partner_id) FILTER (WHERE status IN %1$s) AS active_partners,
                    COUNT(DISTINCT customer_id) FILTER (WHERE status IN %1$s) AS active_buyers
                FROM analytics.order_facts
                WHERE created_at >= :periodFrom
                """.formatted(ACTIVE, CANCELLED_ALL) + windowFilter);
        period.setParameter("periodFrom", periodFrom);
        bindPartner(period, partnerId, periodTo);
        Object[] p = (Object[]) period.getSingleResult();
        long orders = l(p[0]);
        long cancelled = l(p[4]);
        long activeBuyers = l(p[6]);
        long totalAttempts = orders + cancelled;

        // Новый — первый заказ вообще выпал на этот период; вернувшийся — у
        // него уже был заказ раньше, и он снова купил в этом периоде.
        Query buyers = em.createNativeQuery("""
                WITH firsts AS (
                    SELECT customer_id, MIN(created_at) AS first_at
                    FROM analytics.order_facts
                    WHERE status IN %1$s%2$s
                    GROUP BY customer_id
                ),
                period_buyers AS (
                    SELECT DISTINCT customer_id FROM analytics.order_facts
                    WHERE created_at >= :periodFrom AND status IN %1$s%3$s
                )
                SELECT
                    COUNT(*) FILTER (WHERE f.first_at >= :periodFrom) AS new_buyers,
                    COUNT(*) FILTER (WHERE f.first_at < :periodFrom) AS returning_buyers
                FROM period_buyers b JOIN firsts f ON f.customer_id = b.customer_id
                """.formatted(ACTIVE, partnerFilter, windowFilter));
        buyers.setParameter("periodFrom", periodFrom);
        bindPartner(buyers, partnerId, periodTo);
        Object[] bRow = (Object[]) buyers.getSingleResult();

        Query top = em.createNativeQuery("""
                SELECT partner_id, COALESCE(SUM(total_amount), 0) AS gmv, COUNT(*) AS orders
                FROM analytics.order_facts
                WHERE created_at >= :periodFrom AND status IN %1$s%2$s
                GROUP BY partner_id
                ORDER BY gmv DESC
                LIMIT 5
                """.formatted(ACTIVE, windowFilter));
        top.setParameter("periodFrom", periodFrom);
        bindPartner(top, partnerId, periodTo);
        @SuppressWarnings("unchecked")
        List<Object[]> topRows = top.getResultList();
        List<kz.foodsave.analyticsservice.domain.bi.BiProjections.TopPartner> topPartners = new ArrayList<>(topRows.size());
        for (Object[] r : topRows) {
            topPartners.add(new kz.foodsave.analyticsservice.domain.bi.BiProjections.TopPartner(
                    (java.util.UUID) r[0], d(r[1]), l(r[2])));
        }

        return new kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard(
                l(t[0]), d(t[1]),
                orders, d(p[1]), d(p[2]), d(p[3]),
                l(bRow[0]), l(bRow[1]), l(p[5]),
                totalAttempts == 0 ? 0.0 : (double) cancelled / totalAttempts * 100.0,
                activeBuyers == 0 ? 0.0 : (double) orders / activeBuyers,
                topPartners);
    }

    private static void bindPartner(Query query, java.util.UUID partnerId, Instant periodTo) {
        if (partnerId != null) query.setParameter("partnerId", partnerId);
        if (periodTo != null) query.setParameter("periodTo", periodTo);
    }

    /**
     * Отмены и неявки по заведениям за [from, to) — для ежедневного отчёта:
     * из одной группировки получаются и итоги по платформе, и список
     * заведений, у которых их набралось много.
     *
     * @return строки {partner_id, cancelled (без неявок), no_shows}, только ненулевые
     */
    @SuppressWarnings("unchecked")
    public List<CancellationRow> cancellationsByPartner(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT partner_id,
                       COUNT(*) FILTER (WHERE status <> 'NO_SHOW') AS cancelled,
                       COUNT(*) FILTER (WHERE status = 'NO_SHOW')  AS no_shows
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to AND status IN %s
                GROUP BY partner_id
                """.formatted(CANCELLED_ALL));
        q.setParameter("from", from);
        q.setParameter("to", to);
        List<Object[]> rows = q.getResultList();
        List<CancellationRow> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new CancellationRow((java.util.UUID) r[0], l(r[1]), l(r[2])));
        }
        return out;
    }

    public record CancellationRow(java.util.UUID partnerId, long cancelled, long noShows) {
        public long total() { return cancelled + noShows; }
    }

    /**
     * Покупатели, чей последний активный заказ попал в окно [windowStart, windowEnd)
     * — для суточного reactivation-джоба. Окно в сутки, чтобы каждый попал в
     * выборку ровно один раз, а не пушился каждый день, пока не купит снова.
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> customersLastOrderedBetween(Instant windowStart, Instant windowEnd) {
        Query q = em.createNativeQuery("""
                SELECT customer_id, MAX(created_at) AS last_order
                FROM analytics.order_facts
                WHERE status NOT IN %s
                GROUP BY customer_id
                HAVING MAX(created_at) >= :windowStart AND MAX(created_at) < :windowEnd
                """.formatted(PushCampaignRepository.NOT_AN_ORDER));
        q.setParameter("windowStart", windowStart);
        q.setParameter("windowEnd", windowEnd);
        return q.getResultList();
    }

    private static void bindWindow(Query query, Instant from, Instant to) {
        query.setParameter("from", from);
        query.setParameter("to", to);
    }

    private static java.time.LocalDate toLocalDate(Object o) {
        if (o instanceof java.time.LocalDate ld) return ld;
        if (o instanceof java.sql.Date sd) return sd.toLocalDate();
        return java.time.LocalDate.parse(o.toString().substring(0, 10));
    }

    private static long l(Object o) { return o == null ? 0L : ((Number) o).longValue(); }
    private static double d(Object o) { return o == null ? 0.0 : ((Number) o).doubleValue(); }

    private static Instant toInstant(Object o) {
        if (o instanceof Instant i) return i;
        if (o instanceof java.sql.Timestamp ts) return ts.toInstant();
        if (o instanceof java.time.OffsetDateTime odt) return odt.toInstant();
        if (o instanceof java.time.LocalDateTime ldt) return ldt.toInstant(java.time.ZoneOffset.UTC);
        return Instant.now();
    }
}
