package kz.foodsave.geoservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Gap-analysis (screens 84,107): спрос (notify-подписки) vs предложение (партнёры) по городам.
 * Чисто из данных geo-сервиса; глубокий спрос по заказам — через analytics (отдельный заход).
 */
@Service
public class GapAnalysisService {

    @PersistenceContext
    private EntityManager em;

    /**
     * Город подписки «Notify me». Приложение не присылает cityId, поэтому почти у всех
     * подписок city_id пустой — без этой подстановки спрос по городам был нулевым.
     * Пустой город = ближайший центр города в пределах {@link #CITY_RADIUS_M}.
     */
    static final int CITY_RADIUS_M = 60_000;
    private static final String CENTER = "ST_SetSRID(ST_MakePoint(c2.center_longitude::float8, c2.center_latitude::float8), 4326)::geography";
    static final String SUB_CITY = "COALESCE(ns.city_id, (SELECT c2.id FROM geo.cities c2"
            + " WHERE c2.center_latitude IS NOT NULL AND c2.center_longitude IS NOT NULL"
            + " AND ST_DWithin(ns.geo_point, " + CENTER + ", " + CITY_RADIUS_M + ")"
            + " ORDER BY ST_Distance(ns.geo_point, " + CENTER + ") LIMIT 1))";

    public record CityGap(UUID cityId, long partners, long demandSubscriptions, double gapScore,
                          String cityName) {}

    /** Точка заведения на карте админки. */
    public record PartnerPoint(UUID partnerId, UUID cityId, double latitude, double longitude,
                               boolean active) {}

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<PartnerPoint> partnerPoints() {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT partner_id, city_id, latitude, longitude, is_active
                FROM geo.partner_locations
                """).getResultList();
        return rows.stream().map(r -> new PartnerPoint(
                (UUID) r[0], (UUID) r[1],
                ((Number) r[2]).doubleValue(), ((Number) r[3]).doubleValue(),
                (Boolean) r[4])).toList();
    }

    /**
     * Разбор по районам одного города.
     *
     * @param partners      заведений внутри границ района
     * @param demand        подписок на уведомления внутри тех же границ
     * @param gapScore      во сколько раз спрос обгоняет предложение
     * @param hasBoundary   у района задан полигон; без него считать нечего
     */
    public record DistrictGap(UUID districtId, String name, boolean active,
                              long partners, long customers, long demand, double gapScore,
                              boolean hasBoundary) {}


    /**
     * Районы города с числом заведений, клиентов и подписок внутри границ.
     *
     * <p>Город целиком отвечает на вопрос «куда идти», но не на вопрос «куда
     * именно»: в Астане спрос на Левом берегу и в Промзоне — разные истории.
     * Точку заведения и точку подписки кладём в полигон района через PostGIS,
     * поэтому район без границ честно помечается как несчитаемый.</p>
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<DistrictGap> byDistrict(UUID cityId) {
        String sql = """
                SELECT d.id,
                       d.name,
                       d.active,
                       d.boundary_geojson IS NOT NULL AS has_boundary,
                       COALESCE(p.cnt, 0) AS partners,
                       COALESCE(s.cnt, 0) AS demand,
                       COALESCE(s.people, 0) AS customers
                FROM geo.districts d
                LEFT JOIN LATERAL (
                    SELECT COUNT(*) cnt
                    FROM geo.partner_locations pl
                    WHERE pl.is_active
                      AND d.boundary_geojson IS NOT NULL
                      AND ST_Contains(ST_GeomFromGeoJSON(d.boundary_geojson),
                                      pl.geo_point::geometry)
                ) p ON TRUE
                LEFT JOIN LATERAL (
                    SELECT COUNT(*) cnt, COUNT(DISTINCT ns.user_id) people
                    FROM geo.notify_subscriptions ns
                    WHERE ns.active
                      AND d.boundary_geojson IS NOT NULL
                      AND ST_Contains(ST_GeomFromGeoJSON(d.boundary_geojson),
                                      ns.geo_point::geometry)
                ) s ON TRUE
                WHERE d.city_id = :cityId
                ORDER BY d.name
                """;
        List<Object[]> rows = em.createNativeQuery(sql)
                .setParameter("cityId", cityId)
                .getResultList();
        return rows.stream().map(r -> {
            long partners = ((Number) r[4]).longValue();
            long demand = ((Number) r[5]).longValue();
            long customers = ((Number) r[6]).longValue();
            // Без заведений любая подписка — чистый пробел, поэтому делим на
            // единицу: иначе получилась бы бесконечность.
            double score = demand / (double) Math.max(partners, 1);
            return new DistrictGap((UUID) r[0], (String) r[1], (Boolean) r[2],
                    partners, customers, demand, Math.round(score * 100) / 100.0,
                    (Boolean) r[3]);
        }).toList();
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<CityGap> byCity() {
        Query q = em.createNativeQuery("""
                SELECT c.id,
                       COALESCE(p.cnt, 0) AS partners,
                       COALESCE(s.cnt, 0) AS demand,
                       c.name_ru
                FROM geo.cities c
                LEFT JOIN (SELECT city_id, COUNT(*) cnt FROM geo.partner_locations
                           WHERE is_active = TRUE GROUP BY city_id) p ON p.city_id = c.id
                LEFT JOIN (SELECT {SUB_CITY} AS city_id, COUNT(*) cnt
                           FROM geo.notify_subscriptions ns
                           WHERE ns.active = TRUE GROUP BY 1) s ON s.city_id = c.id
                ORDER BY demand DESC
                """.replace("{SUB_CITY}", SUB_CITY));
        List<Object[]> rows = q.getResultList();
        List<CityGap> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            UUID cityId = (r[0] instanceof UUID u) ? u : UUID.fromString(r[0].toString());
            long partners = ((Number) r[1]).longValue();
            long demand = ((Number) r[2]).longValue();
            // gapScore: спрос на одного партнёра (выше = сильнее недобор предложения)
            double gap = partners == 0 ? demand : (double) demand / partners;
            out.add(new CityGap(cityId, partners, demand, gap, (String) r[3]));
        }
        return out;
    }

    public record DayCount(java.time.LocalDate day, long count) {}

    /**
     * Рост спроса по дням: новые notify-подписки за последние {@code days} дней.
     * Единственный временной ряд, который geo-сервис может дать сам — заказы
     * и деньги знает только analytics. Дни без подписок возвращаются нулём,
     * иначе график графика ломается на пропусках.
     */
    public List<DayCount> demandTrend(int days) {
        return demandTrend(days, null);
    }

    /** То же по одному городу (cityId = null — все города). */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<DayCount> demandTrend(int days, UUID cityId) {
        days = Math.max(1, Math.min(days, 366));
        Query q = em.createNativeQuery("""
                SELECT date_trunc('day', ns.created_at)::date AS day, COUNT(*)
                FROM geo.notify_subscriptions ns
                WHERE ns.created_at >= :from {CITY}
                GROUP BY 1
                """.replace("{CITY}", cityId == null ? "" : "AND " + SUB_CITY + " = :cityId"));
        q.setParameter("from", java.time.Instant.now().minus(days, java.time.temporal.ChronoUnit.DAYS));
        if (cityId != null) q.setParameter("cityId", cityId);
        List<Object[]> rows = q.getResultList();
        java.util.Map<java.time.LocalDate, Long> byDay = new java.util.HashMap<>();
        for (Object[] r : rows) {
            // Hibernate 6 отдаёт DATE как LocalDate, старые драйверы — как java.sql.Date.
            java.time.LocalDate day = r[0] instanceof java.sql.Date sd ? sd.toLocalDate()
                    : r[0] instanceof java.time.LocalDate ld ? ld : java.time.LocalDate.parse(r[0].toString());
            byDay.put(day, ((Number) r[1]).longValue());
        }
        java.time.LocalDate today = java.time.LocalDate.now();
        List<DayCount> out = new ArrayList<>(days);
        for (int i = days - 1; i >= 0; i--) {
            java.time.LocalDate day = today.minusDays(i);
            out.add(new DayCount(day, byDay.getOrDefault(day, 0L)));
        }
        return out;
    }

    /**
     * Ячейка сетки города: спрос и предложение без нарисованных районов.
     *
     * @param south   нижняя граница ячейки (широта)
     * @param west    левая граница (долгота)
     * @param partners активных заведений в ячейке
     * @param demand   активных подписок «Notify me» в ячейке
     * @param customers разных людей среди этих подписок
     * @param gapScore  подписок на заведение (без заведений — делим на 1)
     */
    public record GridCell(String id, double latitude, double longitude,
                           double south, double west, double north, double east,
                           long partners, long demand, long customers, double gapScore) {}

    /**
     * Спрос и предложение по квадратам {@code cellM}×{@code cellM} метров вокруг города.
     * Районы с границами заводят не везде (в базе их может не быть совсем), а вопрос
     * «где не хватает заведений» должен отвечаться всегда — сетка не требует разметки.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<GridCell> grid(UUID cityId, int cellM) {
        int cell = Math.max(300, Math.min(cellM, 5000));
        List<Object[]> center = em.createNativeQuery(
                        "SELECT center_latitude, center_longitude FROM geo.cities WHERE id = :id")
                .setParameter("id", cityId).getResultList();
        if (center.isEmpty()) return List.of();
        Object[] c = center.get(0);
        List<Object[]> partners = em.createNativeQuery("""
                SELECT latitude, longitude FROM geo.partner_locations
                WHERE is_active AND city_id = :cityId
                """).setParameter("cityId", cityId).getResultList();
        List<Object[]> subs = em.createNativeQuery("""
                SELECT ns.latitude, ns.longitude, ns.user_id FROM geo.notify_subscriptions ns
                WHERE ns.active AND {SUB_CITY} = :cityId
                """.replace("{SUB_CITY}", SUB_CITY)).setParameter("cityId", cityId).getResultList();
        double lat0 = c[0] != null ? ((Number) c[0]).doubleValue()
                : partners.isEmpty() ? 43.24 : ((Number) partners.get(0)[0]).doubleValue();
        double dLat = cell / 111_320.0;
        double dLng = cell / (111_320.0 * Math.cos(Math.toRadians(lat0)));

        record Acc(long[] n, java.util.Set<Object> people) {}
        java.util.Map<String, Acc> cells = new java.util.LinkedHashMap<>();
        java.util.function.BiFunction<Double, Double, Acc> at = (lat, lng) -> cells.computeIfAbsent(
                (long) Math.floor(lat / dLat) + ":" + (long) Math.floor(lng / dLng),
                k -> new Acc(new long[2], new java.util.HashSet<>()));
        for (Object[] p : partners) {
            at.apply(((Number) p[0]).doubleValue(), ((Number) p[1]).doubleValue()).n()[0]++;
        }
        for (Object[] s : subs) {
            Acc a = at.apply(((Number) s[0]).doubleValue(), ((Number) s[1]).doubleValue());
            a.n()[1]++;
            a.people().add(s[2]);
        }
        List<GridCell> out = new ArrayList<>(cells.size());
        cells.forEach((key, a) -> {
            String[] ij = key.split(":");
            double south = Long.parseLong(ij[0]) * dLat;
            double west = Long.parseLong(ij[1]) * dLng;
            long p = a.n()[0];
            long d = a.n()[1];
            double score = Math.round(d / (double) Math.max(p, 1) * 100) / 100.0;
            out.add(new GridCell(key, south + dLat / 2, west + dLng / 2, south, west, south + dLat, west + dLng,
                    p, d, a.people().size(), score));
        });
        out.sort(java.util.Comparator.comparingDouble(GridCell::gapScore).reversed()
                .thenComparing(java.util.Comparator.comparingLong(GridCell::demand).reversed()));
        return out;
    }
}
