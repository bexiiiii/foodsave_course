package kz.foodsave.analyticsservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import kz.foodsave.analyticsservice.domain.HourBucket;
import kz.foodsave.analyticsservice.domain.PartnerOverview;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Native-SQL сводки кабинета партнёра поверх analytics.order_facts и analytics.box_listings.
 * Дни и часы считаются в зоне партнёра (AT TIME ZONE), а не в UTC, как в старых heatmap.
 */
@Repository
public class PartnerOverviewRepository {

    private static final String ACTIVE = "('CONFIRMED','READY','COMPLETED')";
    private static final String CUSTOMER_CANCELLED = "('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE')";

    @PersistenceContext
    private EntityManager em;

    /** Итоги окна [from, to): статусы, деньги, боксы, покупатели. boxesListed — из box_listings. */
    public PartnerOverview.Totals totals(UUID partnerId, Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT COUNT(*),
                       COUNT(*) FILTER (WHERE o.status = 'COMPLETED'),
                       COUNT(*) FILTER (WHERE o.status IN """ + CUSTOMER_CANCELLED + """
                       ),
                       COUNT(*) FILTER (WHERE o.status = 'PARTNER_CANCELLED'),
                       COUNT(*) FILTER (WHERE o.status = 'NO_SHOW'),
                       COUNT(*) FILTER (WHERE o.status = 'EXPIRED'),
                       COUNT(*) FILTER (WHERE o.status IN """ + ACTIVE + """
                       ),
                       COALESCE(SUM(o.total_amount) FILTER (WHERE o.status IN """ + ACTIVE + """
                       ), 0),
                       COALESCE(SUM(o.quantity) FILTER (WHERE o.status IN """ + ACTIVE + """
                       ), 0),
                       COALESCE(SUM(o.food_weight_grams) FILTER (WHERE o.status = 'COMPLETED'), 0),
                       COUNT(DISTINCT o.customer_id) FILTER (WHERE o.status IN """ + ACTIVE + """
                       )
                FROM analytics.order_facts o
                WHERE o.partner_id = :partnerId
                  AND o.created_at >= :from AND o.created_at < :to
                """);
        bind(q, partnerId, from, to);
        Object[] r = (Object[]) q.getSingleResult();

        Query listed = em.createNativeQuery("""
                SELECT COALESCE(SUM(l.quantity), 0)
                FROM analytics.box_listings l
                WHERE l.partner_id = :partnerId
                  AND l.created_at >= :from AND l.created_at < :to
                """);
        bind(listed, partnerId, from, to);
        long boxesListed = l(listed.getSingleResult());

        return new PartnerOverview.Totals(l(r[0]), l(r[1]), l(r[2]), l(r[3]), l(r[4]), l(r[5]),
                l(r[6]), bd(r[7]), l(r[8]), boxesListed, l(r[9]), l(r[10]));
    }

    /** Ряд по дням окна в зоне tz; дни без заказов дополняются нулями. */
    @SuppressWarnings("unchecked")
    public List<PartnerOverview.Day> daily(UUID partnerId, Instant from, Instant to,
                                           LocalDate firstDay, LocalDate lastDay, String tz) {
        Query q = em.createNativeQuery("""
                SELECT CAST(date_trunc('day', o.created_at AT TIME ZONE :tz) AS date) AS day,
                       COUNT(*),
                       COUNT(*) FILTER (WHERE o.status = 'COMPLETED'),
                       COUNT(*) FILTER (WHERE o.status IN """ + CUSTOMER_CANCELLED + """
                        OR o.status = 'PARTNER_CANCELLED'),
                       COUNT(*) FILTER (WHERE o.status = 'NO_SHOW'),
                       COALESCE(SUM(o.total_amount) FILTER (WHERE o.status IN """ + ACTIVE + """
                       ), 0),
                       COALESCE(SUM(o.quantity) FILTER (WHERE o.status IN """ + ACTIVE + """
                       ), 0)
                FROM analytics.order_facts o
                WHERE o.partner_id = :partnerId
                  AND o.created_at >= :from AND o.created_at < :to
                GROUP BY 1
                ORDER BY 1
                """);
        bind(q, partnerId, from, to);
        q.setParameter("tz", tz);
        java.util.Map<LocalDate, PartnerOverview.Day> byDay = new java.util.HashMap<>();
        for (Object[] r : (List<Object[]>) q.getResultList()) {
            LocalDate day = toLocalDate(r[0]);
            byDay.put(day, new PartnerOverview.Day(day, l(r[1]), l(r[2]), l(r[3]), l(r[4]), bd(r[5]), l(r[6])));
        }
        List<PartnerOverview.Day> out = new ArrayList<>();
        for (LocalDate d = firstDay; !d.isAfter(lastDay); d = d.plusDays(1)) {
            out.add(byDay.getOrDefault(d, new PartnerOverview.Day(d, 0, 0, 0, 0, BigDecimal.ZERO, 0)));
        }
        return out;
    }

    /** Заказы с продажей по дню недели × часу оформления в зоне tz. */
    public List<HourBucket> orderHeatmap(UUID partnerId, Instant from, Instant to, String tz) {
        Query q = em.createNativeQuery("""
                SELECT EXTRACT(ISODOW FROM o.created_at AT TIME ZONE :tz) AS dow,
                       EXTRACT(HOUR FROM o.created_at AT TIME ZONE :tz)   AS hour,
                       COUNT(*)
                FROM analytics.order_facts o
                WHERE o.partner_id = :partnerId
                  AND o.created_at >= :from AND o.created_at < :to
                  AND o.status IN """ + ACTIVE + """

                GROUP BY 1, 2
                ORDER BY 1, 2
                """);
        return buckets(q, partnerId, from, to, tz);
    }

    /** Выданные заказы по дню недели × часу выдачи (completed_at) в зоне tz. */
    public List<HourBucket> pickupHeatmap(UUID partnerId, Instant from, Instant to, String tz) {
        Query q = em.createNativeQuery("""
                SELECT EXTRACT(ISODOW FROM o.completed_at AT TIME ZONE :tz) AS dow,
                       EXTRACT(HOUR FROM o.completed_at AT TIME ZONE :tz)   AS hour,
                       COUNT(*)
                FROM analytics.order_facts o
                WHERE o.partner_id = :partnerId
                  AND o.status = 'COMPLETED'
                  AND o.completed_at >= :from AND o.completed_at < :to
                GROUP BY 1, 2
                ORDER BY 1, 2
                """);
        return buckets(q, partnerId, from, to, tz);
    }

    /** Покупатели окна: сколько впервые купили у заведения и сколько сделали 2+ заказа. */
    public PartnerOverview.Customers customers(UUID partnerId, Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                WITH win AS (
                    SELECT o.customer_id, COUNT(*) AS n
                    FROM analytics.order_facts o
                    WHERE o.partner_id = :partnerId
                      AND o.created_at >= :from AND o.created_at < :to
                      AND o.status IN """ + ACTIVE + """

                    GROUP BY o.customer_id
                ),
                firsts AS (
                    SELECT o.customer_id, MIN(o.created_at) AS first_at
                    FROM analytics.order_facts o
                    WHERE o.partner_id = :partnerId
                      AND o.status IN """ + ACTIVE + """

                      AND o.customer_id IN (SELECT customer_id FROM win)
                    GROUP BY o.customer_id
                )
                SELECT COUNT(*),
                       COUNT(*) FILTER (WHERE f.first_at >= :from),
                       COUNT(*) FILTER (WHERE w.n >= 2)
                FROM win w JOIN firsts f ON f.customer_id = w.customer_id
                """);
        bind(q, partnerId, from, to);
        Object[] r = (Object[]) q.getSingleResult();
        long total = l(r[0]);
        long fresh = l(r[1]);
        return new PartnerOverview.Customers(total, fresh, total - fresh, l(r[2]));
    }

    @SuppressWarnings("unchecked")
    private static List<HourBucket> buckets(Query q, UUID partnerId, Instant from, Instant to, String tz) {
        bind(q, partnerId, from, to);
        q.setParameter("tz", tz);
        List<HourBucket> out = new ArrayList<>();
        for (Object[] r : (List<Object[]>) q.getResultList()) {
            out.add(new HourBucket((Number) r[0], (Number) r[1], (Number) r[2]));
        }
        return out;
    }

    private static void bind(Query q, UUID partnerId, Instant from, Instant to) {
        q.setParameter("partnerId", partnerId);
        q.setParameter("from", from);
        q.setParameter("to", to);
    }

    private static long l(Object o) {
        return o == null ? 0L : ((Number) o).longValue();
    }

    private static BigDecimal bd(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof BigDecimal b) return b;
        return BigDecimal.valueOf(((Number) o).doubleValue());
    }

    private static LocalDate toLocalDate(Object o) {
        if (o instanceof LocalDate ld) return ld;
        if (o instanceof java.sql.Date sd) return sd.toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }
}
