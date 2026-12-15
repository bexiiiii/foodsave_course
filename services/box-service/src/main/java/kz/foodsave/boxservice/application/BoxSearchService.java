package kz.foodsave.boxservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.grpc.PartnerCategoryClient;
import kz.foodsave.shared.domain.pagination.Cursor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * §15.9 — поиск + фильтры + keyset-курсорная пагинация.
 *
 * <p>Все индексы — partial по {@code hidden=false AND status='AVAILABLE'}, чтобы
 * горячий путь читал минимум I/O. tsvector — GENERATED STORED → автоматически
 * обновляется при UPDATE.</p>
 */
@Service
public class BoxSearchService {

    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final int MAX_PAGE_SIZE = 50;
    private static final int DEFAULT_PAGE_SIZE = 20;

    @PersistenceContext
    private EntityManager em;

    private final PartnerCategoryClient partnerCategories;
    private final PartnerExposureRestrictions exposureRestrictions;

    public BoxSearchService(PartnerCategoryClient partnerCategories,
                            PartnerExposureRestrictions exposureRestrictions) {
        this.partnerCategories = partnerCategories;
        this.exposureRestrictions = exposureRestrictions;
    }

    @Transactional(readOnly = true)
    public Cursor.Page<Box> search(SearchInput in) {
        int size = clamp(in.size(), 1, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);

        Sort sort = in.sort() == null ? Sort.RECENT : in.sort();
        // sort=distance/recommended требуют lat/lon; иначе fallback к RECENT
        if ((sort == Sort.DISTANCE || sort == Sort.RECOMMENDED) && (in.lat() == null || in.lon() == null)) {
            sort = Sort.RECENT;
        }

        StringBuilder sql = new StringBuilder("SELECT b.* ");
        if (sort == Sort.DISTANCE || sort == Sort.RECOMMENDED) {
            sql.append(", ST_Distance(b.geo_point, ST_MakePoint(:lon, :lat)::geography) AS dist_m ");
        }
        if (sort == Sort.RECOMMENDED) {
            // Next Best Offer, версия без ML: ближе, дешевле не относительно,
            // а по скидке, меньше осталось — и уже что-то продано (спрос).
            sql.append("""
                    , GREATEST(0, 30 - ST_Distance(b.geo_point, ST_MakePoint(:lon, :lat)::geography) / 100)
                      + COALESCE(b.discount_percent, 0) * 0.4
                      + (CASE WHEN b.quantity_available <= 2 THEN 10 ELSE 0 END)
                      + LEAST(20, (b.quantity_total - b.quantity_available) * 2)
                      AS nbo_score
                    """);
        }
        sql.append("FROM boxes.boxes b WHERE b.hidden = FALSE AND b.status = 'AVAILABLE' "
                        + BoxVisibilitySql.customerVisible("b"));

        Map<String, Object> p = new HashMap<>();

        // q — полнотекст (prefix-match через to_tsquery)
        if (notBlank(in.q())) {
            sql.append("AND b.search_tsv @@ to_tsquery('simple', :q) ");
            p.put("q", buildPrefixQuery(in.q()));
        }
        // categories — чипсы главного экрана. В одном списке приходят и виды
        // заведений (bakery, cafe), и категории блюд (dessert, ready): бокс
        // подходит, если подходит его заведение ИЛИ он сам. Раньше смотрели
        // только на заведение, и «Десерты», «Готовая еда» всегда были пусты.
        if (notEmpty(in.categories())) {
            List<UUID> partnerIds = partnerCategories.partnersInCategories(in.categories());
            if (partnerIds == null || partnerIds.isEmpty()) {
                // partner-service недоступен или нет таких заведений — остаются категории блюд.
                sql.append("AND b.food_categories && CAST(:cats AS text[]) ");
            } else {
                sql.append("AND (b.partner_id = ANY(:partnerIds) OR b.food_categories && CAST(:cats AS text[])) ");
                p.put("partnerIds", partnerIds.toArray(new UUID[0]));
            }
            p.put("cats", in.categories().toArray(new String[0]));
        }
        // foodCategories — только категории блюд, отдельный фильтр для нового экрана фильтров.
        if (notEmpty(in.foodCategories())) {
            sql.append("AND b.food_categories && CAST(:foodCats AS text[]) ");
            p.put("foodCats", in.foodCategories().toArray(new String[0]));
        }
        if (in.priceMin() != null) { sql.append("AND b.price >= :priceMin "); p.put("priceMin", in.priceMin()); }
        if (in.priceMax() != null) { sql.append("AND b.price <= :priceMax "); p.put("priceMax", in.priceMax()); }
        if (in.discountMin() != null) {
            sql.append("AND b.discount_percent >= :discountMin ");
            p.put("discountMin", in.discountMin());
        }
        if (in.maxLeft() != null) {
            sql.append("AND b.quantity_available <= :maxLeft ");
            p.put("maxLeft", in.maxLeft());
        }
        if (in.onlyPartners() != null) {
            // Пустой список — у человека нет любимых мест: показывать нечего.
            sql.append("AND b.partner_id = ANY(:onlyPartners) ");
            p.put("onlyPartners", in.onlyPartners().toArray(new UUID[0]));
        }
        if (notEmpty(in.dietary())) {
            sql.append("AND b.dietary_tags && CAST(:dietary AS text[]) ");
            p.put("dietary", in.dietary().toArray(new String[0]));
        }
        if (Boolean.TRUE.equals(in.openNow())) {
            sql.append("AND now() BETWEEN b.pickup_window_start AND b.pickup_window_end ");
        }
        if (notBlank(in.pickupWindow())) {
            applyPickupWindow(sql, p, in.pickupWindow());
        }
        if (in.lat() != null && in.lon() != null && in.radiusMeters() != null) {
            sql.append("AND ST_DWithin(b.geo_point, ST_MakePoint(:lon, :lat)::geography, :radius) ");
            p.put("radius", in.radiusMeters());
        }
        // Координаты передаём, только если запрос их использует (сортировка по расстоянию,
        // рекомендации, радиус). Иначе «Новое» и «Дешевле» с координатами падали:
        // параметр :lon задан, а в SQL его нет.
        boolean geoInSql = sort == Sort.DISTANCE || sort == Sort.RECOMMENDED || in.radiusMeters() != null;
        if (in.lat() != null && in.lon() != null && geoInSql) {
            p.putIfAbsent("lat", in.lat());
            p.putIfAbsent("lon", in.lon());
        }

        // ── keyset cursor ────────────────────────────────────────────────
        Cursor.Decoded c = Cursor.decode(in.cursor());
        switch (sort) {
            case RECENT -> {
                if (c != null) {
                    sql.append("AND (b.created_at, b.id) < (CAST(:cAt AS TIMESTAMPTZ), CAST(:cId AS UUID)) ");
                    p.put("cAt", Instant.ofEpochSecond(Long.parseLong(c.sortValue())));
                    p.put("cId", c.lastId());
                }
                sql.append("ORDER BY b.created_at DESC, b.id DESC ");
            }
            case PRICE -> {
                if (c != null) {
                    sql.append("AND (b.price, b.id) > (CAST(:cPrice AS NUMERIC), CAST(:cId AS UUID)) ");
                    p.put("cPrice", new BigDecimal(c.sortValue()));
                    p.put("cId", c.lastId());
                }
                sql.append("ORDER BY b.price ASC, b.id ASC ");
            }
            case DISCOUNT -> {
                if (c != null) {
                    sql.append("AND (COALESCE(b.discount_percent, 0), b.id) < " +
                               "(CAST(:cDisc AS NUMERIC), CAST(:cId AS UUID)) ");
                    p.put("cDisc", new BigDecimal(c.sortValue()));
                    p.put("cId", c.lastId());
                }
                sql.append("ORDER BY b.discount_percent DESC NULLS LAST, b.id ASC ");
            }
            case DISTANCE -> {
                if (c != null) {
                    sql.append("AND (ST_Distance(b.geo_point, ST_MakePoint(:lon, :lat)::geography), b.id) > " +
                               "(CAST(:cDist AS DOUBLE PRECISION), CAST(:cId AS UUID)) ");
                    p.put("cDist", Double.parseDouble(c.sortValue()));
                    p.put("cId", c.lastId());
                }
                sql.append("ORDER BY dist_m ASC, b.id ASC ");
            }
            case RECOMMENDED -> {
                if (c != null) {
                    sql.append("AND (nbo_score, b.id) < (CAST(:cScore AS NUMERIC), CAST(:cId AS UUID)) ");
                    p.put("cScore", new BigDecimal(c.sortValue()));
                    p.put("cId", c.lastId());
                }
                sql.append("ORDER BY nbo_score DESC, b.id ASC ");
            }
        }
        sql.append("LIMIT :limit");
        p.put("limit", size + 1);     // +1 чтобы понять, есть ли next page

        Query q = em.createNativeQuery(sql.toString(), Box.class);
        p.forEach(q::setParameter);
        @SuppressWarnings("unchecked")
        List<Box> rows = q.getResultList();

        boolean hasMore = rows.size() > size;
        if (hasMore) rows = rows.subList(0, size);

        // A box with a future pickup window remains discoverable while its
        // venue is closed. Otherwise the evening catalog becomes empty even
        // though customers can reserve tomorrow's available boxes.
        Box cursorRow = rows.isEmpty() ? null : rows.get(rows.size() - 1);
        // Critical partners remain reachable through direct links/search, but are
        // not boosted in the discovery feed after two bad completed weeks.
        if (sort == Sort.RECOMMENDED) {
            java.util.Set<UUID> restricted = exposureRestrictions.restrictedAmong(
                    rows.stream().map(Box::getPartnerId).toList());
            rows = rows.stream().sorted(java.util.Comparator.comparing(
                    b -> restricted.contains(b.getPartnerId()))).toList();
        }
        String nextCursor = null;
        if (hasMore && cursorRow != null) {
            Box last = cursorRow;
            nextCursor = switch (sort) {
                case RECENT   -> Cursor.encode(String.valueOf(last.getCreatedAt().getEpochSecond()), last.getId());
                case PRICE    -> Cursor.encode(last.getPrice().toPlainString(), last.getId());
                case DISCOUNT -> Cursor.encode(
                        (last.getDiscountPercent() == null ? "0" : last.getDiscountPercent().toPlainString()),
                        last.getId());
                case DISTANCE -> {
                    // distance не в Box-entity — повторяем PostGIS-вызов одной строкой.
                    Number d = (Number) em.createNativeQuery(
                            "SELECT ST_Distance(geo_point, ST_MakePoint(:lon,:lat)::geography) " +
                            "FROM boxes.boxes WHERE id = :id")
                            .setParameter("lon", in.lon()).setParameter("lat", in.lat())
                            .setParameter("id", last.getId())
                            .getSingleResult();
                    yield Cursor.encode(String.valueOf(d.doubleValue()), last.getId());
                }
                case RECOMMENDED -> {
                    // nbo_score не в Box-entity — тот же приём, что для DISTANCE.
                    Number s = (Number) em.createNativeQuery("""
                            SELECT GREATEST(0, 30 - ST_Distance(geo_point, ST_MakePoint(:lon, :lat)::geography) / 100)
                                   + COALESCE(discount_percent, 0) * 0.4
                                   + (CASE WHEN quantity_available <= 2 THEN 10 ELSE 0 END)
                                   + LEAST(20, (quantity_total - quantity_available) * 2)
                            FROM boxes.boxes WHERE id = :id
                            """)
                            .setParameter("lon", in.lon()).setParameter("lat", in.lat())
                            .setParameter("id", last.getId())
                            .getSingleResult();
                    yield Cursor.encode(String.valueOf(s.doubleValue()), last.getId());
                }
            };
        }
        // items — LAZY, а DTO собирается уже вне транзакции: без прогрева
        // сериализация падает с LazyInitializationException.
        rows.forEach(box -> box.getItems().size());
        return new Cursor.Page<>(rows, nextCursor, hasMore);
    }

    @Transactional(readOnly = true)
    public Facets facets(Double lat, Double lon, Integer radiusMeters) {
        StringBuilder base = new StringBuilder(
                "FROM boxes.boxes b WHERE b.hidden = FALSE AND b.status = 'AVAILABLE' "
                        + BoxVisibilitySql.customerVisible("b"));
        Map<String, Object> p = new HashMap<>();
        if (lat != null && lon != null && radiusMeters != null) {
            base.append("AND ST_DWithin(b.geo_point, ST_MakePoint(:lon, :lat)::geography, :radius) ");
            p.put("lat", lat); p.put("lon", lon); p.put("radius", radiusMeters);
        }

        // Считаем боксы по заведениям локально, а слаги категорий берём у partner-service.
        Query partnerCountsQ = em.createNativeQuery(
                "SELECT b.partner_id, COUNT(*) " + base + "GROUP BY b.partner_id");
        p.forEach(partnerCountsQ::setParameter);
        @SuppressWarnings("unchecked")
        List<Object[]> partnerRows = partnerCountsQ.getResultList();

        Map<UUID, Long> countByPartner = new LinkedHashMap<>();
        for (Object[] row : partnerRows) {
            countByPartner.put(toUuid(row[0]), ((Number) row[1]).longValue());
        }

        Map<UUID, List<String>> slugsByPartner = partnerCategories.categoriesOf(countByPartner.keySet());
        Map<String, Long> countBySlug = new LinkedHashMap<>();
        slugsByPartner.forEach((partnerId, slugs) -> {
            long boxes = countByPartner.getOrDefault(partnerId, 0L);
            for (String slug : slugs) countBySlug.merge(slug, boxes, Long::sum);
        });

        List<FacetBucket> venueCats = countBySlug.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .map(e -> new FacetBucket(e.getKey(), e.getValue(), "ESTABLISHMENT"))
                .toList();

        // Категории блюд считаются по самим боксам.
        Query foodQ = em.createNativeQuery(
                "SELECT cat, COUNT(*) FROM (" +
                "  SELECT unnest(food_categories) AS cat " + base + ") s GROUP BY cat ORDER BY COUNT(*) DESC");
        p.forEach(foodQ::setParameter);
        @SuppressWarnings("unchecked")
        List<Object[]> foodRows = foodQ.getResultList();
        List<FacetBucket> dishCats = new ArrayList<>();
        for (Object[] r : foodRows) dishCats.add(new FacetBucket((String) r[0], ((Number) r[1]).longValue(), "DISH"));

        List<FacetBucket> cats = new ArrayList<>(venueCats);
        cats.addAll(dishCats);

        // price range
        Query priceQ = em.createNativeQuery(
                "SELECT MIN(price), MAX(price) " + base);
        p.forEach(priceQ::setParameter);
        Object[] pr = (Object[]) priceQ.getSingleResult();
        BigDecimal pmin = pr == null || pr[0] == null ? BigDecimal.ZERO : (BigDecimal) pr[0];
        BigDecimal pmax = pr == null || pr[1] == null ? BigDecimal.ZERO : (BigDecimal) pr[1];

        // discount range
        Query discQ = em.createNativeQuery(
                "SELECT MIN(discount_percent), MAX(discount_percent) " + base +
                "AND discount_percent IS NOT NULL");
        p.forEach(discQ::setParameter);
        Object[] dr = (Object[]) discQ.getSingleResult();
        BigDecimal dmin = dr == null || dr[0] == null ? BigDecimal.ZERO : (BigDecimal) dr[0];
        BigDecimal dmax = dr == null || dr[1] == null ? BigDecimal.ZERO : (BigDecimal) dr[1];

        // dietary
        Query dietQ = em.createNativeQuery(
                "SELECT tag, COUNT(*) FROM (" +
                "  SELECT unnest(dietary_tags) AS tag " + base + ") s GROUP BY tag ORDER BY COUNT(*) DESC");
        p.forEach(dietQ::setParameter);
        @SuppressWarnings("unchecked")
        List<Object[]> dietRows = dietQ.getResultList();
        List<FacetBucket> diet = new ArrayList<>();
        for (Object[] r : dietRows) diet.add(new FacetBucket((String) r[0], ((Number) r[1]).longValue(), "DIETARY"));

        return new Facets(cats, new Range(pmin, pmax), new Range(dmin, dmax), diet, venueCats, dishCats,
                List.of("RECENT", "DISTANCE", "PRICE", "DISCOUNT", "RECOMMENDED"),
                List.of("now", "today", "tomorrow"));
    }

    // ────────────────────────── helpers ──────────────────────────

    private static void applyPickupWindow(StringBuilder sql, Map<String, Object> p, String w) {
        String wl = w.toLowerCase();
        switch (wl) {
            case "now" -> sql.append("AND now() BETWEEN b.pickup_window_start AND b.pickup_window_end ");
            case "today" -> {
                LocalDate today = LocalDate.now(KZ);
                p.put("dayStart", today.atStartOfDay(KZ).toInstant());
                p.put("dayEnd",   today.plusDays(1).atStartOfDay(KZ).toInstant());
                sql.append("AND b.pickup_window_start >= :dayStart AND b.pickup_window_start < :dayEnd ");
            }
            case "tomorrow" -> {
                LocalDate tomorrow = LocalDate.now(KZ).plusDays(1);
                p.put("dayStart", tomorrow.atStartOfDay(KZ).toInstant());
                p.put("dayEnd",   tomorrow.plusDays(1).atStartOfDay(KZ).toInstant());
                sql.append("AND b.pickup_window_start >= :dayStart AND b.pickup_window_start < :dayEnd ");
            }
            default -> { /* ignore unknown */ }
        }
    }

    private static String buildPrefixQuery(String q) {
        // Безопасный билд tsquery — все токены через :*, AND-объединены.
        String cleaned = q.replaceAll("[^\\p{L}\\p{N} ]", " ").trim();
        if (cleaned.isEmpty()) return "*:*";
        String[] tokens = cleaned.split("\\s+");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) out.append(" & ");
            out.append(tokens[i]).append(":*");
        }
        return out.toString();
    }

    private static int clamp(Integer v, int min, int max, int def) {
        if (v == null) return def;
        return Math.max(min, Math.min(max, v));
    }

    private static UUID toUuid(Object value) {
        return value instanceof UUID uuid ? uuid : UUID.fromString(String.valueOf(value));
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }
    private static boolean notEmpty(List<?> l) { return l != null && !l.isEmpty(); }

    /**
     * RECOMMENDED — Next Best Offer, версия без ML: distance + discount +
     * scarcity + popularity одним весовым скором. previous_partner_score и
     * time_score из advisory doc CTO сюда не входят — box-service не знает
     * историю заказов и не должен дёргать за ней order-service на каждый
     * поиск; это кандидат для отдельного recommendation-сервиса, когда
     * появится, а не для строки в SQL здесь.
     */
    public enum Sort { RECENT, PRICE, DISCOUNT, DISTANCE, RECOMMENDED }

    public record SearchInput(
            String q,
            List<String> categories,
            BigDecimal priceMin, BigDecimal priceMax,
            BigDecimal discountMin,
            String pickupWindow,
            List<String> dietary,
            Boolean openNow,
            Double lat, Double lon, Integer radiusMeters,
            Sort sort,
            String cursor,
            Integer size,
            List<String> foodCategories,
            /** «Осталось мало»: только боксы, которых осталось не больше этого числа. */
            Integer maxLeft,
            /** «Любимые места»: только боксы этих заведений. */
            List<UUID> onlyPartners
    ) {
        /** Без быстрых фильтров главной. */
        public SearchInput(String q, List<String> categories, BigDecimal priceMin, BigDecimal priceMax,
                           BigDecimal discountMin, String pickupWindow, List<String> dietary, Boolean openNow,
                           Double lat, Double lon, Integer radiusMeters, Sort sort, String cursor, Integer size,
                           List<String> foodCategories) {
            this(q, categories, priceMin, priceMax, discountMin, pickupWindow, dietary, openNow,
                    lat, lon, radiusMeters, sort, cursor, size, foodCategories, null, null);
        }
    }

    /** kind: ESTABLISHMENT — вид заведения, DISH — категория блюда, DIETARY — диета. */
    public record FacetBucket(String value, long count, String kind) {}
    public record Range(BigDecimal min, BigDecimal max) {}
    public record Facets(
            /** Всё вместе, как раньше: и заведения, и блюда. */
            List<FacetBucket> categories,
            Range priceRange, Range discountRange,
            List<FacetBucket> dietary,
            List<FacetBucket> establishmentCategories,
            List<FacetBucket> dishCategories,
            /** Допустимые значения sort. */
            List<String> sorts,
            /** Допустимые значения pickupWindow. */
            List<String> pickupWindows) {}
}
