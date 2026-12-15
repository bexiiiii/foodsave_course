package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.orderservice.application.AdminOrderLabels;
import kz.foodsave.orderservice.domain.OrderInsightsRepository;
import kz.foodsave.orderservice.domain.OrderStatus;
import kz.foodsave.orderservice.grpc.GrpcClients;
import kz.foodsave.proto.partner.PartnerIdsRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Поведение покупателей для админки: привычки одного человека и RFM-сегменты
 * всей базы. Дополняет {@link AdminCustomerController} (/stats, /venues, /boxes).
 *
 * Покупка — выданный заказ (COMPLETED). Время — Алматы.
 */
@RestController
@RequestMapping("/api/v1/admin/customers")
@Tag(name = "Customers (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminCustomerInsightsController {

    private static final Logger log = LoggerFactory.getLogger(AdminCustomerInsightsController.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Almaty");

    /** С этого числа выданных заказов в одном заведении покупатель — его постоянный гость. */
    static final int REGULAR_AT_VENUE = 3;
    static final int MONTHS_SHOWN = 24;

    private final OrderInsightsRepository repo;
    private final AdminOrderLabels labels;
    private final GrpcClients grpc;

    public AdminCustomerInsightsController(OrderInsightsRepository repo, AdminOrderLabels labels, GrpcClients grpc) {
        this.repo = repo;
        this.labels = labels;
        this.grpc = grpc;
    }

    /* ------------------------------------------------------------ */
    /* Один покупатель                                              */
    /* ------------------------------------------------------------ */

    public record Month(String month, long orders, long completed, BigDecimal spent) {}

    /**
     * @param regularSince дата {@value #REGULAR_AT_VENUE}-го выданного заказа здесь; null — пока не постоянный
     */
    public record VenueLoyalty(UUID partnerId, String partnerName, long orders, long completed, long noShows,
                               long cancels, BigDecimal spent, Instant firstOrderAt, Instant lastOrderAt,
                               Instant regularSince, double share) {}

    public record CategoryShare(String slug, long completed) {}

    /**
     * @param regularSince        с какого дня постоянный покупатель FoodSave (3-я покупка)
     * @param monthsActive        сколько разных месяцев покупал
     * @param streakMonths        сколько месяцев подряд покупал, считая текущий или прошлый
     * @param avgDaysBetween      средний зазор между покупками
     * @param repeatRate          доля покупок в заведениях, где он уже покупал раньше (0..1)
     * @param weekday             покупки по дням недели (0 = Пн)
     * @param hour                покупки по часам 0..23
     * @param statuses            все заказы по статусам
     * @param boxesSaved          спасено боксов (штук в выданных заказах)
     */
    public record Insights(UUID customerId, long orders, long completed, BigDecimal spent, BigDecimal avgCheck,
                           Instant firstOrderAt, Instant firstPurchaseAt, Instant lastPurchaseAt, Instant regularSince,
                           long monthsActive, long streakMonths, Long avgDaysBetween, double repeatRate,
                           long boxesSaved, long noShows, long lateCancels, long cancels, long partnerCancels,
                           Map<String, Long> statuses, List<Month> months, long[] weekday, long[] hour,
                           List<VenueLoyalty> venues, List<CategoryShare> categories) {}

    @Operation(summary = "Привычки покупателя: регулярность, любимые заведения, время покупок",
            description = "customerId — Keycloak id. months — по месяцам от первого заказа (не больше 24 последних). "
                    + "venues — заведения по числу заказов с датой, с которой человек их постоянный гость "
                    + "(3-й выданный заказ). categories — категории заведений, где он покупал.")
    @GetMapping("/{customerId}/insights")
    @Transactional(readOnly = true)
    public Insights insights(@PathVariable UUID customerId) {
        List<Object[]> rows = repo.customerFacts(customerId);
        long orders = rows.size();
        long completed = 0, boxes = 0, noShows = 0, late = 0, cancels = 0, partnerCancels = 0;
        BigDecimal spent = BigDecimal.ZERO;
        Instant firstOrder = null, firstPurchase = null, lastPurchase = null, regularSince = null;
        Map<String, Long> statuses = new LinkedHashMap<>();
        long[] weekday = new long[7];
        long[] hour = new long[24];
        Map<YearMonth, long[]> monthCounts = new HashMap<>();
        Map<YearMonth, BigDecimal> monthSpent = new HashMap<>();
        Map<UUID, long[]> venue = new LinkedHashMap<>(); // orders, completed, noShows, cancels
        Map<UUID, BigDecimal> venueSpent = new HashMap<>();
        Map<UUID, Instant[]> venueDates = new HashMap<>(); // first, last, regularSince
        long repeatPurchases = 0;
        List<Instant> purchases = new ArrayList<>();

        for (Object[] r : rows) {
            OrderStatus s = (OrderStatus) r[0];
            Instant at = (Instant) r[1];
            UUID partner = (UUID) r[2];
            int qty = r[3] == null ? 1 : ((Number) r[3]).intValue();
            BigDecimal amount = r[4] == null ? BigDecimal.ZERO : (BigDecimal) r[4];
            statuses.merge(s.name(), 1L, Long::sum);
            if (firstOrder == null) firstOrder = at;
            YearMonth ym = YearMonth.from(at.atZone(ZONE));
            long[] mc = monthCounts.computeIfAbsent(ym, k -> new long[2]);
            mc[0]++;
            long[] vc = venue.computeIfAbsent(partner, k -> new long[4]);
            vc[0]++;
            Instant[] vd = venueDates.computeIfAbsent(partner, k -> new Instant[3]);
            if (vd[0] == null) vd[0] = at;
            vd[1] = at;
            switch (s) {
                case COMPLETED -> {
                    if (vc[1] > 0) repeatPurchases++;
                    completed++;
                    vc[1]++;
                    if (vc[1] == REGULAR_AT_VENUE) vd[2] = at;
                    if (completed == 3) regularSince = at;
                    boxes += qty;
                    spent = spent.add(amount);
                    venueSpent.merge(partner, amount, BigDecimal::add);
                    mc[1]++;
                    monthSpent.merge(ym, amount, BigDecimal::add);
                    if (firstPurchase == null) firstPurchase = at;
                    lastPurchase = at;
                    purchases.add(at);
                    ZonedDateTime z = at.atZone(ZONE);
                    weekday[z.getDayOfWeek().getValue() - 1]++;
                    hour[z.getHour()]++;
                }
                case NO_SHOW -> { noShows++; vc[2]++; }
                case CANCELLED_LATE -> { late++; cancels++; vc[3]++; }
                case CANCELLED, CANCELLED_EARLY -> { cancels++; vc[3]++; }
                case PARTNER_CANCELLED -> partnerCancels++;
                default -> { }
            }
        }

        BigDecimal avg = completed == 0 ? BigDecimal.ZERO : spent.divide(BigDecimal.valueOf(completed), 0, RoundingMode.HALF_UP);
        Long avgGap = purchases.size() < 2 ? null
                : Math.max(1, Duration.between(purchases.get(0), purchases.get(purchases.size() - 1)).toDays() / (purchases.size() - 1));

        // Месяцы: от первого заказа (не раньше 24 месяцев назад) по текущий, без пропусков.
        List<Month> months = new ArrayList<>();
        YearMonth now = YearMonth.now(ZONE);
        if (firstOrder != null) {
            YearMonth start = YearMonth.from(firstOrder.atZone(ZONE));
            if (start.isBefore(now.minusMonths(MONTHS_SHOWN - 1))) start = now.minusMonths(MONTHS_SHOWN - 1);
            for (YearMonth m = start; !m.isAfter(now); m = m.plusMonths(1)) {
                long[] c = monthCounts.getOrDefault(m, new long[2]);
                months.add(new Month(m.toString(), c[0], c[1], monthSpent.getOrDefault(m, BigDecimal.ZERO)));
            }
        }
        long monthsActive = monthCounts.values().stream().filter(c -> c[1] > 0).count();
        long streak = 0;
        YearMonth cursor = now;
        if (monthCounts.getOrDefault(cursor, new long[2])[1] == 0) cursor = cursor.minusMonths(1);
        while (monthCounts.getOrDefault(cursor, new long[2])[1] > 0) {
            streak++;
            cursor = cursor.minusMonths(1);
        }

        Map<UUID, String> names = labels.partnerNames(venue.keySet());
        final long totalOrders = orders;
        List<VenueLoyalty> venues = venue.entrySet().stream()
                .map(e -> {
                    long[] c = e.getValue();
                    Instant[] d = venueDates.get(e.getKey());
                    return new VenueLoyalty(e.getKey(), names.get(e.getKey()), c[0], c[1], c[2], c[3],
                            venueSpent.getOrDefault(e.getKey(), BigDecimal.ZERO), d[0], d[1], d[2],
                            totalOrders == 0 ? 0 : (double) c[0] / totalOrders);
                })
                .sorted(Comparator.comparingLong(VenueLoyalty::completed).reversed()
                        .thenComparing(Comparator.comparingLong(VenueLoyalty::orders).reversed()))
                .toList();

        Map<String, Long> cat = new HashMap<>();
        Map<UUID, List<String>> slugs = categoriesOf(venue.keySet());
        for (var e : venue.entrySet()) {
            for (String slug : slugs.getOrDefault(e.getKey(), List.of())) cat.merge(slug, e.getValue()[1], Long::sum);
        }
        List<CategoryShare> categories = cat.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .map(e -> new CategoryShare(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(CategoryShare::completed).reversed())
                .toList();

        return new Insights(customerId, orders, completed, spent, avg, firstOrder, firstPurchase, lastPurchase,
                regularSince, monthsActive, streak, avgGap, completed == 0 ? 0 : (double) repeatPurchases / completed,
                boxes, noShows, late, cancels, partnerCancels, statuses, months, weekday, hour, venues, categories);
    }

    private Map<UUID, List<String>> categoriesOf(java.util.Collection<UUID> partnerIds) {
        if (partnerIds.isEmpty()) return Map.of();
        try {
            var resp = grpc.partner().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getPartnerCategories(PartnerIdsRequest.newBuilder()
                            .addAllPartnerIds(partnerIds.stream().map(UUID::toString).toList()).build());
            Map<UUID, List<String>> out = new HashMap<>();
            for (var pc : resp.getPartnersList()) out.put(UUID.fromString(pc.getPartnerId()), List.copyOf(pc.getCategorySlugsList()));
            return out;
        } catch (Exception e) {
            log.warn("cannot resolve partner categories for customer insights: {}", e.getMessage());
            return Map.of();
        }
    }

    /* ------------------------------------------------------------ */
    /* Сегменты базы                                                */
    /* ------------------------------------------------------------ */

    /**
     * RFM-сегмент по выданным заказам:
     * <ul>
     *   <li>CHURNED — последняя покупка больше 90 дней назад;</li>
     *   <li>AT_RISK — 46–90 дней назад;</li>
     *   <li>LOYAL — свежий (до 45 дней) и не меньше 10 покупок или 5 покупок на 50 000 ₸;</li>
     *   <li>REGULAR — свежий и 3+ покупок;</li>
     *   <li>NEW — свежий и 1–2 покупки;</li>
     *   <li>NO_PURCHASE — заказывал, но ни разу не забрал.</li>
     * </ul>
     */
    public enum Segment { NEW, REGULAR, LOYAL, AT_RISK, CHURNED, NO_PURCHASE }

    static final long FRESH_DAYS = 45;
    static final long CHURN_DAYS = 90;

    static Segment segmentOf(long completed, BigDecimal spent, Long recencyDays) {
        if (completed == 0 || recencyDays == null) return Segment.NO_PURCHASE;
        if (recencyDays > CHURN_DAYS) return Segment.CHURNED;
        if (recencyDays > FRESH_DAYS) return Segment.AT_RISK;
        if (completed >= 10 || (completed >= 5 && spent.compareTo(BigDecimal.valueOf(50_000)) >= 0)) return Segment.LOYAL;
        if (completed >= 3) return Segment.REGULAR;
        return Segment.NEW;
    }

    /** R, F, M — 1..5 (5 — лучше): свежесть, частота, деньги. */
    public record RfmRow(UUID customerId, Segment segment, long orders, long completed, BigDecimal spent,
                         BigDecimal avgCheck, Instant firstPurchaseAt, Instant lastPurchaseAt, Long recencyDays,
                         long noShows, long cancels, int r, int f, int m) {}

    public record SegmentCount(Segment segment, long customers, BigDecimal spent, long completed) {}

    public record Segments(long customers, List<SegmentCount> segments, List<RfmRow> rows, long totalRows) {}

    @Operation(summary = "RFM-сегменты покупателей",
            description = "Сегменты всех, кто хоть раз заказывал: NEW | REGULAR | LOYAL | AT_RISK | CHURNED | NO_PURCHASE "
                    + "(правила — в описании Segment). segment — показать строки только этого сегмента; "
                    + "sort=recency|frequency|monetary (по умолчанию monetary), page/size (до 200).")
    @GetMapping("/segments")
    @Transactional(readOnly = true)
    public Segments segments(@RequestParam(required = false) Segment segment,
                             @RequestParam(defaultValue = "monetary") String sort,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "50") int size) {
        Instant now = Instant.now();
        List<RfmRow> all = new ArrayList<>();
        for (Object[] r : repo.customerAggregates()) {
            UUID id = (UUID) r[0];
            long orders = num(r[1]);
            long completed = num(r[2]);
            BigDecimal spent = r[3] == null ? BigDecimal.ZERO : new BigDecimal(r[3].toString());
            Instant first = (Instant) r[4];
            Instant last = (Instant) r[5];
            Long recency = last == null ? null : ChronoUnit.DAYS.between(last, now);
            BigDecimal avg = completed == 0 ? BigDecimal.ZERO : spent.divide(BigDecimal.valueOf(completed), 0, RoundingMode.HALF_UP);
            all.add(new RfmRow(id, segmentOf(completed, spent, recency), orders, completed, spent, avg, first, last,
                    recency, num(r[6]), num(r[7]), rScore(recency), fScore(completed), mScore(spent)));
        }
        Map<Segment, long[]> counts = new LinkedHashMap<>();
        Map<Segment, BigDecimal> spentBy = new HashMap<>();
        for (Segment s : Segment.values()) counts.put(s, new long[2]);
        for (RfmRow row : all) {
            long[] c = counts.get(row.segment());
            c[0]++;
            c[1] += row.completed();
            spentBy.merge(row.segment(), row.spent(), BigDecimal::add);
        }
        List<SegmentCount> segs = counts.entrySet().stream()
                .map(e -> new SegmentCount(e.getKey(), e.getValue()[0], spentBy.getOrDefault(e.getKey(), BigDecimal.ZERO), e.getValue()[1]))
                .toList();
        Comparator<RfmRow> order = switch (sort.toLowerCase(Locale.ROOT)) {
            case "recency" -> Comparator.comparing(RfmRow::recencyDays, Comparator.nullsLast(Comparator.naturalOrder()));
            case "frequency" -> Comparator.comparingLong(RfmRow::completed).reversed();
            default -> Comparator.comparing(RfmRow::spent).reversed();
        };
        List<RfmRow> filtered = all.stream().filter(x -> segment == null || x.segment() == segment).sorted(order).toList();
        int sz = Math.max(1, Math.min(200, size));
        int fromIdx = Math.min(filtered.size(), Math.max(0, page) * sz);
        int toIdx = Math.min(filtered.size(), fromIdx + sz);
        return new Segments(all.size(), segs, filtered.subList(fromIdx, toIdx), filtered.size());
    }

    static int rScore(Long days) {
        if (days == null) return 1;
        if (days <= 7) return 5;
        if (days <= 21) return 4;
        if (days <= 45) return 3;
        if (days <= 90) return 2;
        return 1;
    }

    static int fScore(long completed) {
        if (completed >= 20) return 5;
        if (completed >= 10) return 4;
        if (completed >= 5) return 3;
        if (completed >= 2) return 2;
        return 1;
    }

    static int mScore(BigDecimal spent) {
        long v = spent.longValue();
        if (v >= 100_000) return 5;
        if (v >= 50_000) return 4;
        if (v >= 20_000) return 3;
        if (v >= 5_000) return 2;
        return 1;
    }

    private static long num(Object v) {
        return v == null ? 0 : ((Number) v).longValue();
    }

    /* ------------------------------------------------------------ */
    /* Постоянные гости заведений                                   */
    /* ------------------------------------------------------------ */

    public record Regular(UUID partnerId, String partnerName, UUID customerId, long completed,
                          Instant firstAt, Instant lastAt, BigDecimal spent) {}

    @Operation(summary = "Постоянные гости заведений",
            description = "Пары заведение × покупатель с минимум minOrders выданными заказами (по умолчанию 3), "
                    + "больше всего покупок сверху. partnerId — одно заведение; limit до 500.")
    @GetMapping("/regulars")
    @Transactional(readOnly = true)
    public List<Regular> regulars(@RequestParam(required = false) UUID partnerId,
                                  @RequestParam(defaultValue = "" + REGULAR_AT_VENUE) int minOrders,
                                  @RequestParam(defaultValue = "100") int limit) {
        List<Object[]> rows = repo.regulars(partnerId == null, partnerId == null ? new UUID(0L, 0L) : partnerId,
                Math.max(1, minOrders), PageRequest.of(0, Math.max(1, Math.min(500, limit))));
        Map<UUID, String> names = labels.partnerNames(rows.stream().map(r -> (UUID) r[0]).distinct().toList());
        return rows.stream().map(r -> new Regular((UUID) r[0], names.get((UUID) r[0]), (UUID) r[1], num(r[2]),
                (Instant) r[3], (Instant) r[4], r[5] == null ? BigDecimal.ZERO : new BigDecimal(r[5].toString()))).toList();
    }
}
