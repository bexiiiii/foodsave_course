package kz.foodsave.analyticsservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Гео-аналитика: заказы, GMV, боксы, покупатели и выдача по городам и заведениям за окно
 * и за такое же окно до него. Город и координаты заведения — из partner-service
 * ({@link PartnerDirectory}), в order_facts их нет. Покупатели по городу считаются как
 * уникальные люди, а не сумма по заведениям: один человек в двух кофейнях — один покупатель.
 */
@Service
public class GeoAnalyticsService {

    private static final String ACTIVE = "('CONFIRMED','READY','COMPLETED')";
    private static final String CANCELLED =
            "('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','PARTNER_CANCELLED','EXPIRED','REFUNDED')";

    @PersistenceContext
    private EntityManager em;

    private final PartnerDirectory directory;

    public GeoAnalyticsService(PartnerDirectory directory) {
        this.directory = directory;
    }

    /**
     * @param orders       все заказы, созданные в окне
     * @param completed    выданные
     * @param noShow       покупатель не пришёл
     * @param cancelled    отмены, просрочки оплаты и возвраты
     * @param gmv          оборот по оплаченным и выданным (CONFIRMED/READY/COMPLETED), ₸
     * @param revenue      комиссия платформы с них, ₸
     * @param boxes        боксов в них
     * @param customers    уникальных покупателей
     * @param newCustomers покупателей, чей первый заказ на платформе попал в окно
     * @param foodKg       спасено еды по выданным, кг
     */
    public record Metrics(long orders, long completed, long noShow, long cancelled, double gmv,
                          double revenue, long boxes, long customers, long newCustomers, double foodKg) {
        static final Metrics ZERO = new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /** cityId = null — город заведения неизвестен (partner-service не ответил). */
    public record CityRow(String cityId, Metrics current, Metrics previous, long partnersWithOrders) {}

    public record PartnerRow(UUID partnerId, String name, String cityId, Double latitude, Double longitude,
                             Metrics current, Metrics previous) {}

    /** Ряды по дням окна, выровнены по {@link GeoAnalytics#days()}. */
    public record CitySeries(String cityId, long[] orders, double[] gmv, long[] boxes, long[] previousOrders,
                             double[] previousGmv, long[] previousBoxes) {}

    public record GeoAnalytics(Instant from, Instant to, Instant previousFrom, List<LocalDate> days,
                               List<CityRow> cities, List<PartnerRow> partners, List<CitySeries> series) {}

    private record Raw(long orders, long completed, long noShow, long cancelled, double gmv, double revenue,
                       long boxes, long customers, double grams) {}

    @Transactional(readOnly = true)
    public GeoAnalytics build(AnalyticsWindow w) {
        Instant from = w.from();
        Instant to = w.to();
        Duration len = Duration.between(from, to);
        Instant prevFrom = from.minus(len);

        Map<UUID, Raw> cur = perPartner(from, to);
        Map<UUID, Raw> prev = perPartner(prevFrom, from);
        Map<UUID, Set<UUID>> curPeople = people(from, to);
        Map<UUID, Set<UUID>> prevPeople = people(prevFrom, from);
        Map<UUID, UUID> curNew = newcomers(from, to);
        Map<UUID, UUID> prevNew = newcomers(prevFrom, from);

        Set<UUID> ids = new HashSet<>(cur.keySet());
        ids.addAll(prev.keySet());
        Map<UUID, PartnerDirectory.Entry> dir = directory.resolve(ids);

        // Заведения.
        Map<UUID, Long> newByPartnerCur = countBy(curNew);
        Map<UUID, Long> newByPartnerPrev = countBy(prevNew);
        List<PartnerRow> partners = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            PartnerDirectory.Entry e = dir.get(id);
            partners.add(new PartnerRow(id, e == null ? PartnerNames.shortId(id) : e.name(),
                    e == null ? null : e.cityId(), e == null ? null : e.latitude(), e == null ? null : e.longitude(),
                    metrics(cur.get(id), newByPartnerCur.getOrDefault(id, 0L)),
                    metrics(prev.get(id), newByPartnerPrev.getOrDefault(id, 0L))));
        }
        partners.sort((a, b) -> Double.compare(b.current().gmv(), a.current().gmv()));

        // Города: суммы по заведениям, люди — объединением множеств.
        java.util.function.Function<UUID, String> cityOf = id -> {
            PartnerDirectory.Entry e = dir.get(id);
            return e == null ? null : e.cityId();
        };
        Map<String, CityAcc> cities = new LinkedHashMap<>();
        for (UUID id : ids) {
            CityAcc acc = cities.computeIfAbsent(cityOf.apply(id), k -> new CityAcc());
            acc.cur.add(cur.get(id));
            acc.prev.add(prev.get(id));
            if (cur.containsKey(id)) acc.partnersWithOrders++;
            acc.curPeople.addAll(curPeople.getOrDefault(id, Set.of()));
            acc.prevPeople.addAll(prevPeople.getOrDefault(id, Set.of()));
        }
        curNew.values().forEach(pid -> cities.computeIfAbsent(cityOf.apply(pid), k -> new CityAcc()).curNew++);
        prevNew.values().forEach(pid -> cities.computeIfAbsent(cityOf.apply(pid), k -> new CityAcc()).prevNew++);
        List<CityRow> cityRows = new ArrayList<>(cities.size());
        cities.forEach((city, a) -> cityRows.add(new CityRow(city,
                a.cur.toMetrics(a.curPeople.size(), a.curNew),
                a.prev.toMetrics(a.prevPeople.size(), a.prevNew),
                a.partnersWithOrders)));
        cityRows.sort((a, b) -> Double.compare(b.current().gmv(), a.current().gmv()));

        // Дни: текущее окно и такое же предыдущее, по городам.
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = w.firstDay(); !d.isAfter(w.lastDay()); d = d.plusDays(1)) days.add(d);
        LocalDate prevFirst = LocalDate.ofInstant(prevFrom, AnalyticsWindow.KZ);
        Map<String, CitySeries> series = new LinkedHashMap<>();
        daily(from, to, w.firstDay(), days.size(), cityOf, series, false);
        daily(prevFrom, from, prevFirst, days.size(), cityOf, series, true);

        return new GeoAnalytics(from, to, prevFrom, days, cityRows, partners, new ArrayList<>(series.values()));
    }

    private static final class Sum {
        long orders, completed, noShow, cancelled, boxes;
        double gmv, revenue, grams;

        void add(Raw r) {
            if (r == null) return;
            orders += r.orders(); completed += r.completed(); noShow += r.noShow(); cancelled += r.cancelled();
            boxes += r.boxes(); gmv += r.gmv(); revenue += r.revenue(); grams += r.grams();
        }

        Metrics toMetrics(long customers, long newCustomers) {
            return new Metrics(orders, completed, noShow, cancelled, round(gmv), round(revenue), boxes,
                    customers, newCustomers, round(grams / 1000.0));
        }
    }

    private static final class CityAcc {
        final Sum cur = new Sum();
        final Sum prev = new Sum();
        final Set<UUID> curPeople = new HashSet<>();
        final Set<UUID> prevPeople = new HashSet<>();
        long curNew, prevNew, partnersWithOrders;
    }

    private static Metrics metrics(Raw r, long newCustomers) {
        if (r == null) return newCustomers == 0 ? Metrics.ZERO
                : new Metrics(0, 0, 0, 0, 0, 0, 0, 0, newCustomers, 0);
        return new Metrics(r.orders(), r.completed(), r.noShow(), r.cancelled(), round(r.gmv()), round(r.revenue()),
                r.boxes(), r.customers(), newCustomers, round(r.grams() / 1000.0));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static Map<UUID, Long> countBy(Map<UUID, UUID> customerToPartner) {
        Map<UUID, Long> out = new HashMap<>();
        customerToPartner.values().forEach(p -> out.merge(p, 1L, Long::sum));
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, Raw> perPartner(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT partner_id,
                       COUNT(*),
                       COUNT(*) FILTER (WHERE status = 'COMPLETED'),
                       COUNT(*) FILTER (WHERE status = 'NO_SHOW'),
                       COUNT(*) FILTER (WHERE status IN %2$s),
                       COALESCE(SUM(total_amount) FILTER (WHERE status IN %1$s), 0),
                       COALESCE(SUM(platform_amount) FILTER (WHERE status IN %1$s), 0),
                       COALESCE(SUM(quantity) FILTER (WHERE status IN %1$s), 0),
                       COUNT(DISTINCT customer_id),
                       COALESCE(SUM(food_weight_grams) FILTER (WHERE status = 'COMPLETED'), 0)
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to
                GROUP BY partner_id
                """.formatted(ACTIVE, CANCELLED));
        q.setParameter("from", from);
        q.setParameter("to", to);
        Map<UUID, Raw> out = new HashMap<>();
        for (Object[] r : (List<Object[]>) q.getResultList()) {
            out.put(uuid(r[0]), new Raw(l(r[1]), l(r[2]), l(r[3]), l(r[4]), d(r[5]), d(r[6]), l(r[7]), l(r[8]), d(r[9])));
        }
        return out;
    }

    /** Покупатели каждого заведения за окно. */
    @SuppressWarnings("unchecked")
    private Map<UUID, Set<UUID>> people(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT DISTINCT partner_id, customer_id
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to
                """);
        q.setParameter("from", from);
        q.setParameter("to", to);
        Map<UUID, Set<UUID>> out = new HashMap<>();
        for (Object[] r : (List<Object[]>) q.getResultList()) {
            out.computeIfAbsent(uuid(r[0]), k -> new HashSet<>()).add(uuid(r[1]));
        }
        return out;
    }

    /** Новые покупатели окна → заведение их первого заказа. */
    @SuppressWarnings("unchecked")
    private Map<UUID, UUID> newcomers(Instant from, Instant to) {
        Query q = em.createNativeQuery("""
                SELECT customer_id, (array_agg(partner_id ORDER BY created_at))[1]
                FROM analytics.order_facts
                GROUP BY customer_id
                HAVING MIN(created_at) >= :from AND MIN(created_at) < :to
                """);
        q.setParameter("from", from);
        q.setParameter("to", to);
        Map<UUID, UUID> out = new HashMap<>();
        for (Object[] r : (List<Object[]>) q.getResultList()) out.put(uuid(r[0]), uuid(r[1]));
        return out;
    }

    @SuppressWarnings("unchecked")
    private void daily(Instant from, Instant to, LocalDate first, int size,
                       java.util.function.Function<UUID, String> cityOf,
                       Map<String, CitySeries> series, boolean previous) {
        Query q = em.createNativeQuery("""
                SELECT date_trunc('day', created_at AT TIME ZONE 'Asia/Almaty')::date,
                       partner_id,
                       COUNT(*),
                       COALESCE(SUM(total_amount) FILTER (WHERE status IN %1$s), 0),
                       COALESCE(SUM(quantity) FILTER (WHERE status IN %1$s), 0)
                FROM analytics.order_facts
                WHERE created_at >= :from AND created_at < :to
                GROUP BY 1, 2
                """.formatted(ACTIVE));
        q.setParameter("from", from);
        q.setParameter("to", to);
        for (Object[] r : (List<Object[]>) q.getResultList()) {
            int i = (int) java.time.temporal.ChronoUnit.DAYS.between(first, day(r[0]));
            if (i < 0 || i >= size) continue;
            CitySeries s = series.computeIfAbsent(cityOf.apply(uuid(r[1])), c -> new CitySeries(c,
                    new long[size], new double[size], new long[size], new long[size], new double[size], new long[size]));
            if (previous) {
                s.previousOrders()[i] += l(r[2]);
                s.previousGmv()[i] = round(s.previousGmv()[i] + d(r[3]));
                s.previousBoxes()[i] += l(r[4]);
            } else {
                s.orders()[i] += l(r[2]);
                s.gmv()[i] = round(s.gmv()[i] + d(r[3]));
                s.boxes()[i] += l(r[4]);
            }
        }
    }

    private static UUID uuid(Object o) {
        return o instanceof UUID u ? u : UUID.fromString(o.toString());
    }

    private static long l(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static double d(Object o) {
        return o == null ? 0 : ((Number) o).doubleValue();
    }

    private static LocalDate day(Object o) {
        if (o instanceof LocalDate ld) return ld;
        if (o instanceof java.sql.Date sd) return sd.toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }
}
