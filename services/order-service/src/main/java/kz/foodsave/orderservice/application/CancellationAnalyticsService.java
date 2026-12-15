package kz.foodsave.orderservice.application;

import kz.foodsave.orderservice.domain.Order;
import kz.foodsave.orderservice.domain.OrderInsightsRepository;
import kz.foodsave.orderservice.domain.OrderStatus;
import kz.foodsave.orderservice.grpc.GrpcClients;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerIdsRequest;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Аналитика отмен для админки: кто и почему отменяет, где и когда.
 *
 * Период — по дате создания заказа (календарные дни Алматы); доля отмен —
 * от всех заказов, созданных в периоде. Предыдущий период той же длины идёт
 * для сравнения. Кто отменил, выводим из статуса и кода причины:
 * <ul>
 *   <li>CANCELLED / CANCELLED_EARLY / CANCELLED_LATE — покупатель;</li>
 *   <li>PARTNER_CANCELLED с кодом ADMIN_CANCELLED — администратор, иначе заведение;</li>
 *   <li>NO_SHOW — неявка, EXPIRED — не оплачен вовремя (оба — система).</li>
 * </ul>
 */
@Service
public class CancellationAnalyticsService {

    private static final Logger log = LoggerFactory.getLogger(CancellationAnalyticsService.class);

    static final ZoneId ZONE = ZoneId.of("Asia/Almaty");
    static final int MAX_DAYS = 366;
    /** Предохранитель: столько строк за период платформа пока не набирает. */
    static final int MAX_ROWS = 300_000;
    static final int MAX_VENUES = 200;
    static final int MAX_CUSTOMERS = 25;
    static final Duration META_TTL = Duration.ofMinutes(10);

    public static final Set<OrderStatus> CANCELLED = EnumSet.of(OrderStatus.CANCELLED, OrderStatus.CANCELLED_EARLY,
            OrderStatus.CANCELLED_LATE, OrderStatus.PARTNER_CANCELLED, OrderStatus.NO_SHOW, OrderStatus.EXPIRED);

    public enum Actor { CUSTOMER, PARTNER, ADMIN, NO_SHOW, EXPIRED }

    private final OrderInsightsRepository repo;
    private final AdminOrderLabels labels;
    private final GrpcClients grpc;

    /** partnerId → (cityId, slugs, когда прочитано). */
    private final Map<UUID, PartnerMeta> meta = new ConcurrentHashMap<>();

    public CancellationAnalyticsService(OrderInsightsRepository repo, AdminOrderLabels labels, GrpcClients grpc) {
        this.repo = repo;
        this.labels = labels;
        this.grpc = grpc;
    }

    /* ------------------------------------------------------------ */
    /* DTO                                                          */
    /* ------------------------------------------------------------ */

    /**
     * @param cancelled все отмены вместе с неявками и неоплаченными
     * @param customerLate из customer — отмены впритык (CANCELLED_LATE)
     * @param lostGmv сумма отменённых заказов
     */
    public record Totals(long orders, long completed, long cancelled, long customer, long customerLate,
                         long partner, long admin, long noShow, long expired, BigDecimal lostGmv) {}

    public record Day(LocalDate date, long orders, long customer, long partner, long admin,
                      long noShow, long expired, BigDecimal lostGmv) {}

    /** daily — отмены по этой причине по дням периода (как {@code days}). */
    public record Reason(Actor actor, String code, long count, long previous, BigDecimal lostGmv, long[] daily) {}

    public record Venue(UUID partnerId, String partnerName, UUID cityId, long orders, long cancelled,
                        long customer, long partner, long admin, long noShow, long expired,
                        BigDecimal lostGmv, String topReason, Actor topReasonActor) {}

    public record City(UUID cityId, long orders, long cancelled, long noShow, BigDecimal lostGmv) {}

    public record Category(String slug, long orders, long cancelled, long noShow) {}

    public record Canceller(UUID customerId, long orders, long cancels, long late, long noShows,
                            BigDecimal lostGmv, Instant lastAt) {}

    /**
     * @param heat     отмены [день недели 0=Пн][час 0..23] по времени создания заказа
     * @param hourOrders / hourCancels — заказы и отмены по часам
     */
    public record Analytics(Instant from, Instant to, Instant prevFrom, Instant prevTo,
                            Totals totals, Totals previous,
                            List<Day> days, List<Day> prevDays,
                            List<Reason> reasons,
                            List<Venue> venues, List<City> cities, List<Category> categories,
                            long[][] heat, long[] hourOrders, long[] hourCancels,
                            long[] weekdayOrders, long[] weekdayCancels,
                            List<Canceller> customers) {}

    /* ------------------------------------------------------------ */

    /** Кто отменил; null — заказ не отменён. */
    public static Actor actorOf(OrderStatus s, String code) {
        if (s == null) return null;
        return switch (s) {
            case CANCELLED, CANCELLED_EARLY, CANCELLED_LATE -> Actor.CUSTOMER;
            case PARTNER_CANCELLED -> Order.ADMIN_CANCEL_REASON.equals(code) ? Actor.ADMIN : Actor.PARTNER;
            case NO_SHOW -> Actor.NO_SHOW;
            case EXPIRED -> Actor.EXPIRED;
            default -> null;
        };
    }

    /** Код причины для разбивки: у неявки и неоплаты кода нет — берём статус. */
    static String reasonOf(Actor a, String code) {
        if (a == Actor.NO_SHOW) return "NO_SHOW";
        if (a == Actor.EXPIRED) return "EXPIRED";
        if (code == null || code.isBlank()) return "UNKNOWN";
        return a == Actor.PARTNER ? code.trim().toLowerCase(java.util.Locale.ROOT) : code.trim().toUpperCase(java.util.Locale.ROOT);
    }

    /** [from, to) — начало первого дня и начало дня после последнего, по Алматы. */
    public static Instant[] period(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? LocalDate.now(ZONE) : to;
        LocalDate f = from == null ? t.minusDays(29) : from;
        if (f.isAfter(t)) throw new FoodSaveException("VALIDATION_ERROR", "from must not be after to");
        if (ChronoUnit.DAYS.between(f, t) + 1 > MAX_DAYS) {
            throw new FoodSaveException("VALIDATION_ERROR", "Period is limited to " + MAX_DAYS + " days");
        }
        return new Instant[]{f.atStartOfDay(ZONE).toInstant(), t.plusDays(1).atStartOfDay(ZONE).toInstant()};
    }

    private record Fact(OrderStatus status, String code, Instant createdAt, UUID partnerId, UUID boxId,
                        UUID customerId, BigDecimal amount, Actor actor) {
        static Fact of(Object[] r) {
            OrderStatus s = (OrderStatus) r[0];
            String code = (String) r[1];
            BigDecimal amount = r[6] == null ? BigDecimal.ZERO : (BigDecimal) r[6];
            return new Fact(s, code, (Instant) r[2], (UUID) r[3], (UUID) r[4], (UUID) r[5], amount, actorOf(s, code));
        }
    }

    private List<Fact> load(Instant from, Instant to) {
        List<Object[]> raw = repo.facts(from, to, PageRequest.of(0, MAX_ROWS));
        if (raw.size() >= MAX_ROWS) log.warn("cancellation analytics truncated at {} rows", MAX_ROWS);
        List<Fact> out = new ArrayList<>(raw.size());
        for (Object[] r : raw) out.add(Fact.of(r));
        return out;
    }

    @Transactional(readOnly = true)
    public Analytics analytics(LocalDate fromDay, LocalDate toDay) {
        Instant[] p = period(fromDay, toDay);
        Instant from = p[0];
        Instant to = p[1];
        int nDays = (int) ChronoUnit.DAYS.between(from.atZone(ZONE).toLocalDate(), to.atZone(ZONE).toLocalDate());
        LocalDate firstDay = from.atZone(ZONE).toLocalDate();
        LocalDate prevFirstDay = firstDay.minusDays(nDays);
        Instant prevFrom = prevFirstDay.atStartOfDay(ZONE).toInstant();
        Instant prevTo = from;

        List<Fact> cur = load(from, to);
        List<Fact> prev = load(prevFrom, prevTo);

        Totals totals = totals(cur);
        Totals previous = totals(prev);
        List<Day> days = days(cur, firstDay, nDays);
        List<Day> prevDays = days(prev, prevFirstDay, nDays);

        // Причины: текущий период с разбивкой по дням и счёт прошлого периода.
        Map<String, long[]> reasonDaily = new LinkedHashMap<>();
        Map<String, long[]> reasonCount = new HashMap<>(); // [cur, prev]
        Map<String, BigDecimal> reasonGmv = new HashMap<>();
        Map<String, Actor> reasonActor = new HashMap<>();
        for (Fact f : cur) {
            if (f.actor == null) continue;
            String key = f.actor + "|" + reasonOf(f.actor, f.code);
            reasonActor.put(key, f.actor);
            int d = dayIndex(f.createdAt, firstDay, nDays);
            long[] daily = reasonDaily.computeIfAbsent(key, k -> new long[nDays]);
            if (d >= 0) daily[d]++;
            reasonCount.computeIfAbsent(key, k -> new long[2])[0]++;
            reasonGmv.merge(key, f.amount, BigDecimal::add);
        }
        for (Fact f : prev) {
            if (f.actor == null) continue;
            String key = f.actor + "|" + reasonOf(f.actor, f.code);
            reasonActor.putIfAbsent(key, f.actor);
            reasonCount.computeIfAbsent(key, k -> new long[2])[1]++;
        }
        List<Reason> reasons = new ArrayList<>();
        for (var e : reasonCount.entrySet()) {
            String key = e.getKey();
            reasons.add(new Reason(reasonActor.get(key), key.substring(key.indexOf('|') + 1),
                    e.getValue()[0], e.getValue()[1], reasonGmv.getOrDefault(key, BigDecimal.ZERO),
                    reasonDaily.getOrDefault(key, new long[nDays])));
        }
        reasons.sort(Comparator.comparingLong(Reason::count).reversed().thenComparing(Comparator.comparingLong(Reason::previous).reversed()));

        // Заведения.
        Map<UUID, long[]> venueCounts = new HashMap<>(); // orders, cancelled, customer, partner, admin, noShow, expired
        Map<UUID, BigDecimal> venueGmv = new HashMap<>();
        Map<UUID, Map<String, Long>> venueReasons = new HashMap<>();
        for (Fact f : cur) {
            long[] c = venueCounts.computeIfAbsent(f.partnerId, k -> new long[7]);
            c[0]++;
            if (f.actor == null) continue;
            c[1]++;
            c[2 + f.actor.ordinal()]++;
            venueGmv.merge(f.partnerId, f.amount, BigDecimal::add);
            venueReasons.computeIfAbsent(f.partnerId, k -> new HashMap<>())
                    .merge(f.actor + "|" + reasonOf(f.actor, f.code), 1L, Long::sum);
        }
        Map<UUID, String> names = labels.partnerNames(venueCounts.keySet());
        Map<UUID, PartnerMeta> metas = partnerMeta(venueCounts.keySet());
        List<Venue> venues = new ArrayList<>();
        for (var e : venueCounts.entrySet()) {
            long[] c = e.getValue();
            String top = null;
            Actor topActor = null;
            var rs = venueReasons.get(e.getKey());
            if (rs != null) {
                var best = rs.entrySet().stream().max(Map.Entry.comparingByValue()).orElse(null);
                if (best != null) {
                    String k = best.getKey();
                    topActor = Actor.valueOf(k.substring(0, k.indexOf('|')));
                    top = k.substring(k.indexOf('|') + 1);
                }
            }
            PartnerMeta m = metas.get(e.getKey());
            venues.add(new Venue(e.getKey(), names.get(e.getKey()), m == null ? null : m.cityId,
                    c[0], c[1], c[2], c[3], c[4], c[5], c[6],
                    venueGmv.getOrDefault(e.getKey(), BigDecimal.ZERO), top, topActor));
        }
        venues.sort(Comparator.<Venue>comparingDouble(v -> v.orders == 0 ? 0 : (double) v.cancelled / v.orders).reversed()
                .thenComparing(Comparator.comparingLong(Venue::cancelled).reversed()));
        if (venues.size() > MAX_VENUES) venues = new ArrayList<>(venues.subList(0, MAX_VENUES));

        // Города и категории — через заведение.
        Map<UUID, long[]> cityCounts = new HashMap<>();
        Map<UUID, BigDecimal> cityGmv = new HashMap<>();
        Map<String, long[]> catCounts = new HashMap<>();
        for (Fact f : cur) {
            PartnerMeta m = metas.get(f.partnerId);
            UUID city = m == null ? null : m.cityId;
            long[] cc = cityCounts.computeIfAbsent(city == null ? NO_CITY : city, k -> new long[3]);
            cc[0]++;
            if (f.actor != null) {
                cc[1]++;
                if (f.actor == Actor.NO_SHOW) cc[2]++;
                cityGmv.merge(city == null ? NO_CITY : city, f.amount, BigDecimal::add);
            }
            List<String> slugs = m == null || m.slugs.isEmpty() ? List.of("") : m.slugs;
            for (String slug : slugs) {
                long[] k = catCounts.computeIfAbsent(slug, x -> new long[3]);
                k[0]++;
                if (f.actor != null) {
                    k[1]++;
                    if (f.actor == Actor.NO_SHOW) k[2]++;
                }
            }
        }
        List<City> cities = cityCounts.entrySet().stream()
                .map(e -> new City(NO_CITY.equals(e.getKey()) ? null : e.getKey(), e.getValue()[0], e.getValue()[1],
                        e.getValue()[2], cityGmv.getOrDefault(e.getKey(), BigDecimal.ZERO)))
                .sorted(Comparator.comparingLong(City::cancelled).reversed())
                .toList();
        List<Category> categories = catCounts.entrySet().stream()
                .map(e -> new Category(e.getKey().isEmpty() ? null : e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .sorted(Comparator.comparingLong(Category::cancelled).reversed())
                .toList();

        // Время: день недели × час по Алматы.
        long[][] heat = new long[7][24];
        long[] hourOrders = new long[24];
        long[] hourCancels = new long[24];
        long[] weekdayOrders = new long[7];
        long[] weekdayCancels = new long[7];
        for (Fact f : cur) {
            ZonedDateTime z = f.createdAt.atZone(ZONE);
            int h = z.getHour();
            int w = z.getDayOfWeek().getValue() - 1;
            hourOrders[h]++;
            weekdayOrders[w]++;
            if (f.actor != null) {
                hourCancels[h]++;
                weekdayCancels[w]++;
                heat[w][h]++;
            }
        }

        // Кто чаще всех отменяет и не приходит.
        Map<UUID, long[]> byCustomer = new HashMap<>(); // orders, cancels, late, noShows
        Map<UUID, BigDecimal> customerGmv = new HashMap<>();
        Map<UUID, Instant> customerLast = new HashMap<>();
        for (Fact f : cur) {
            long[] c = byCustomer.computeIfAbsent(f.customerId, k -> new long[4]);
            c[0]++;
            if (f.actor == Actor.CUSTOMER || f.actor == Actor.NO_SHOW) {
                if (f.actor == Actor.CUSTOMER) c[1]++;
                if (f.status == OrderStatus.CANCELLED_LATE) c[2]++;
                if (f.actor == Actor.NO_SHOW) c[3]++;
                customerGmv.merge(f.customerId, f.amount, BigDecimal::add);
                customerLast.merge(f.customerId, f.createdAt, (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        List<Canceller> customers = byCustomer.entrySet().stream()
                .filter(e -> e.getValue()[1] + e.getValue()[3] >= 2)
                .map(e -> new Canceller(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3],
                        customerGmv.getOrDefault(e.getKey(), BigDecimal.ZERO), customerLast.get(e.getKey())))
                .sorted(Comparator.<Canceller>comparingLong(c -> c.cancels + c.noShows * 2).reversed()
                        .thenComparing(Comparator.comparingLong(Canceller::orders).reversed()))
                .limit(MAX_CUSTOMERS)
                .toList();

        return new Analytics(from, to, prevFrom, prevTo, totals, previous, days, prevDays, reasons,
                venues, cities, categories, heat, hourOrders, hourCancels, weekdayOrders, weekdayCancels, customers);
    }

    /** Ключ «город не известен» в промежуточных картах (null в HashMap не держим). */
    private static final UUID NO_CITY = new UUID(0L, 0L);

    private static Totals totals(List<Fact> facts) {
        long orders = 0, completed = 0, cancelled = 0, customer = 0, late = 0, partner = 0, admin = 0, noShow = 0, expired = 0;
        BigDecimal lost = BigDecimal.ZERO;
        for (Fact f : facts) {
            orders++;
            if (f.status == OrderStatus.COMPLETED) completed++;
            if (f.actor == null) continue;
            cancelled++;
            lost = lost.add(f.amount);
            switch (f.actor) {
                case CUSTOMER -> {
                    customer++;
                    if (f.status == OrderStatus.CANCELLED_LATE) late++;
                }
                case PARTNER -> partner++;
                case ADMIN -> admin++;
                case NO_SHOW -> noShow++;
                case EXPIRED -> expired++;
            }
        }
        return new Totals(orders, completed, cancelled, customer, late, partner, admin, noShow, expired, lost);
    }

    private static int dayIndex(Instant at, LocalDate first, int n) {
        int d = (int) ChronoUnit.DAYS.between(first, at.atZone(ZONE).toLocalDate());
        return d >= 0 && d < n ? d : -1;
    }

    private static List<Day> days(List<Fact> facts, LocalDate first, int n) {
        long[][] c = new long[n][6];
        BigDecimal[] gmv = new BigDecimal[n];
        java.util.Arrays.fill(gmv, BigDecimal.ZERO);
        for (Fact f : facts) {
            int d = dayIndex(f.createdAt, first, n);
            if (d < 0) continue;
            c[d][0]++;
            if (f.actor == null) continue;
            c[d][1 + f.actor.ordinal()]++;
            gmv[d] = gmv[d].add(f.amount);
        }
        List<Day> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(new Day(first.plusDays(i), c[i][0], c[i][1], c[i][2], c[i][3], c[i][4], c[i][5], gmv[i]));
        }
        return out;
    }

    /* ------------------------------------------------------------ */
    /* Город и категории заведений (partner-service, с кэшем)        */
    /* ------------------------------------------------------------ */

    private record PartnerMeta(UUID cityId, List<String> slugs, Instant loadedAt) {}

    private Map<UUID, PartnerMeta> partnerMeta(java.util.Collection<UUID> ids) {
        Instant now = Instant.now();
        List<UUID> stale = ids.stream()
                .filter(id -> id != null)
                .filter(id -> {
                    PartnerMeta m = meta.get(id);
                    return m == null || m.loadedAt.plus(META_TTL).isBefore(now);
                })
                .limit(MAX_VENUES)
                .toList();
        if (!stale.isEmpty()) {
            Map<UUID, List<String>> slugs = new HashMap<>();
            try {
                var resp = grpc.partner().withDeadlineAfter(3, TimeUnit.SECONDS)
                        .getPartnerCategories(PartnerIdsRequest.newBuilder()
                                .addAllPartnerIds(stale.stream().map(UUID::toString).toList()).build());
                for (var pc : resp.getPartnersList()) {
                    slugs.put(UUID.fromString(pc.getPartnerId()), List.copyOf(pc.getCategorySlugsList()));
                }
            } catch (Exception e) {
                log.warn("cannot resolve partner categories for cancellation analytics: {}", e.getMessage());
            }
            for (UUID id : stale) {
                UUID city = null;
                try {
                    var p = grpc.partner().withDeadlineAfter(2, TimeUnit.SECONDS)
                            .getPartner(GetPartnerRequest.newBuilder().setId(id.toString()).build());
                    if (!p.getCityId().isBlank()) city = UUID.fromString(p.getCityId());
                } catch (Exception e) {
                    log.debug("cannot resolve partner {} city: {}", id, e.getMessage());
                    PartnerMeta old = meta.get(id);
                    if (old != null) city = old.cityId;
                }
                meta.put(id, new PartnerMeta(city, slugs.getOrDefault(id, List.of()), now));
            }
        }
        Map<UUID, PartnerMeta> out = new HashMap<>();
        for (UUID id : ids) {
            PartnerMeta m = id == null ? null : meta.get(id);
            if (m != null) out.put(id, m);
        }
        return out;
    }
}
