package kz.foodsave.partnerservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import kz.foodsave.partnerservice.api.dto.VenueDtos;
import kz.foodsave.partnerservice.domain.AvailabilityRepos;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerRepository;
import kz.foodsave.partnerservice.domain.PartnerStatus;
import kz.foodsave.partnerservice.grpc.DashboardGrpcClients;
import kz.foodsave.proto.box.PartnerBoxCount;
import kz.foodsave.proto.box.PartnerBoxCountsRequest;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Заведения для покупателя: список, карта и публичная карточка.
 *
 * <p>Раньше список и карту приложение собирало из ленты боксов, поэтому
 * заведение пропадало, как только закрывалось или у него кончались боксы,
 * а на пине стоял «0» при живых боксах. Здесь заведения берутся из своей
 * таблицы — все активные в радиусе, — а число боксов спрашивается у
 * box-service тем же условием, что у ленты.</p>
 */
@Service
public class VenueService {

    private static final Logger log = LoggerFactory.getLogger(VenueService.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final String[] DAY_NAMES = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};

    @PersistenceContext
    private EntityManager em;

    private final PartnerRepository partners;
    private final AvailabilityRepos.HoursRepo hours;
    private final OpenStatusService openStatus;
    private final DashboardGrpcClients grpc;
    private final String webBase;

    public VenueService(PartnerRepository partners,
                        AvailabilityRepos.HoursRepo hours,
                        OpenStatusService openStatus,
                        DashboardGrpcClients grpc,
                        @Value("${foodsave.share.web-base:https://foodsave.kz}") String webBase) {
        this.partners = partners;
        this.hours = hours;
        this.openStatus = openStatus;
        this.grpc = grpc;
        this.webBase = webBase.replaceAll("/+$", "");
    }

    public String shareUrl(UUID partnerId) {
        return webBase + "/p/" + partnerId;
    }

    // ────────────────────────── список и карта ──────────────────────────

    /**
     * Активные заведения в радиусе, ближние первыми. Закрытые и без боксов
     * тоже здесь — с openNow=false и availableBoxes=0.
     *
     * @param categories виды заведений (bakery, cafe…); пусто — любые
     * @param onlyWithBoxes true — только те, где сейчас есть что купить
     */
    @Transactional(readOnly = true)
    public List<VenueDtos.VenueCard> nearby(double lat, double lng, int radius, List<String> categories,
                                            boolean onlyOpen, boolean onlyWithBoxes, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT p.id,
                       ST_Distance(ST_SetSRID(ST_MakePoint(CAST(p.longitude AS float8), CAST(p.latitude AS float8)), 4326)::geography,
                                   ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography) AS dist
                FROM partners.partners p
                WHERE p.status = 'ACTIVE' AND p.is_active = TRUE
                  AND p.latitude IS NOT NULL AND p.longitude IS NOT NULL
                  AND ST_DWithin(ST_SetSRID(ST_MakePoint(CAST(p.longitude AS float8), CAST(p.latitude AS float8)), 4326)::geography,
                                 ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
                """);
        if (categories != null && !categories.isEmpty()) {
            sql.append(" AND EXISTS (SELECT 1 FROM partners.partner_categories pc "
                    + "WHERE pc.partner_id = p.id AND pc.category_slug IN (:cats)) ");
        }
        sql.append(" ORDER BY dist ASC LIMIT :limit");
        var q = em.createNativeQuery(sql.toString())
                .setParameter("lat", lat).setParameter("lng", lng)
                .setParameter("radius", radius).setParameter("limit", Math.max(1, Math.min(limit, 200)));
        if (categories != null && !categories.isEmpty()) q.setParameter("cats", categories);
        @SuppressWarnings("unchecked")
        List<Object[]> rows = q.getResultList();

        Map<UUID, Double> distance = new LinkedHashMap<>();
        for (Object[] r : rows) {
            distance.put(r[0] instanceof UUID u ? u : UUID.fromString(r[0].toString()), ((Number) r[1]).doubleValue());
        }
        List<VenueDtos.VenueCard> cards = cards(partners.findAllById(distance.keySet()), distance);
        return cards.stream()
                .filter(c -> !onlyOpen || c.openNow())
                .filter(c -> !onlyWithBoxes || c.availableBoxes() > 0)
                .sorted(Comparator.comparing(c -> c.distanceMeters() == null ? Double.MAX_VALUE : c.distanceMeters()))
                .toList();
    }

    private List<VenueDtos.VenueCard> cards(Collection<Partner> list, Map<UUID, Double> distance) {
        if (list.isEmpty()) return List.of();
        List<UUID> ids = list.stream().map(Partner::getId).toList();
        Set<UUID> closed = Set.copyOf(openStatus.closedAmong(ids));
        Map<UUID, PartnerBoxCount> counts = boxCounts(ids);
        Map<UUID, List<VenueDtos.Category>> cats = categoriesOf(ids);
        // Часы всех заведений одним запросом: раньше был запрос на каждую карточку.
        Map<UUID, List<AvailabilityRepos.HoursRepo.HoursRow>> week = new HashMap<>();
        for (var row : hours.findRawByPartners(ids)) {
            week.computeIfAbsent(row.getPartnerId(), k -> new ArrayList<>()).add(row);
        }
        List<VenueDtos.VenueCard> out = new ArrayList<>(list.size());
        for (Partner p : list) {
            var h = week.getOrDefault(p.getId(), List.of());
            boolean open = !closed.contains(p.getId());
            PartnerBoxCount c = counts.get(p.getId());
            double plat = p.getLatitude().doubleValue();
            double plng = p.getLongitude().doubleValue();
            Double dist = distance.get(p.getId());
            out.add(new VenueDtos.VenueCard(
                    p.getId(), p.getName(), p.getLogoUrl(),
                    coverOf(p, c),
                    p.getAddress(), plat, plng,
                    dist == null ? null : (double) Math.round(dist), VenueDtos.distanceText(dist),
                    open, openStatusText(open, h), summarize(h),
                    p.getRatingCached(), p.getRatingCount(),
                    cats.getOrDefault(p.getId(), List.of()),
                    c == null ? 0 : c.getBoxes(),
                    c == null ? 0 : c.getQuantity(),
                    c == null ? null : BigDecimal.valueOf(c.getMinPriceCents()).movePointLeft(2),
                    VenueDtos.MapLinks.of(plat, plng, p.getName()),
                    shareUrl(p.getId())));
        }
        return out;
    }

    // ────────────────────────── публичная карточка ──────────────────────────

    @Transactional(readOnly = true)
    public VenueDtos.PublicPartnerResponse profile(UUID id, Double lat, Double lng) {
        Partner p = partners.findById(id).orElseThrow(() -> new NotFoundException("Partner", id.toString()));
        var h = hours.findRawByPartner(id);
        boolean open = openStatus.closedAmong(List.of(id)).isEmpty();
        PartnerBoxCount c = boxCounts(List.of(id)).get(id);
        VenueDtos.Location location = null;
        Double dist = null;
        if (p.getLatitude() != null && p.getLongitude() != null) {
            double plat = p.getLatitude().doubleValue();
            double plng = p.getLongitude().doubleValue();
            location = VenueDtos.Location.of(p.getId(), plat, plng, p.getAddress(), p.getName());
            if (lat != null && lng != null) dist = (double) Math.round(haversine(lat, lng, plat, plng));
        }
        return new VenueDtos.PublicPartnerResponse(
                p.getId(), p.getFoodsaveId(), p.getName(), p.getSlug(),
                p.getCityId(), p.getCategoryId(), p.getStatus(),
                p.getAddress(), p.getLatitude(), p.getLongitude(),
                p.getPosType(), p.getLocale(), p.isActive(), p.getCreatedAt(),
                p.getLogoUrl(),
                coverOf(p, c),
                p.getPhotoUrls(),
                p.getRatingCached(), p.getRatingCount(),
                categoriesOf(List.of(id)).getOrDefault(id, List.of()),
                open, openStatusText(open, h), summarize(h),
                h.stream().map(x -> new VenueDtos.DayHours(x.getDayOfWeek(), x.getWorking(), x.getOpenTime(), x.getCloseTime())).toList(),
                c == null ? 0 : c.getBoxes(),
                c == null ? null : BigDecimal.valueOf(c.getMinPriceCents()).movePointLeft(2),
                location, dist, VenueDtos.distanceText(dist), shareUrl(id));
    }

    @Transactional(readOnly = true)
    public Partner publicPartner(UUID id) {
        Partner p = partners.findById(id).orElseThrow(() -> new NotFoundException("Partner", id.toString()));
        if (p.getStatus() != PartnerStatus.ACTIVE) throw new NotFoundException("Partner", id.toString());
        return p;
    }

    // ────────────────────────── вспомогательное ──────────────────────────

    /** Своя обложка заведения; если её не загрузили — фото свежего бокса. */
    private static String coverOf(Partner p, PartnerBoxCount c) {
        if (p.getCoverUrl() != null && !p.getCoverUrl().isBlank()) return p.getCoverUrl();
        return c == null || c.getCoverImageUrl().isBlank() ? null : c.getCoverImageUrl();
    }

    private Map<UUID, PartnerBoxCount> boxCounts(List<UUID> ids) {
        try {
            var resp = grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .countAvailableBoxes(PartnerBoxCountsRequest.newBuilder()
                            .addAllPartnerIds(ids.stream().map(UUID::toString).toList()).build());
            Map<UUID, PartnerBoxCount> out = new HashMap<>();
            for (var c : resp.getCountsList()) out.put(UUID.fromString(c.getPartnerId()), c);
            return out;
        } catch (Exception e) {
            // Без счётчиков заведения всё равно показываем — с нулями.
            log.warn("box counts unavailable: {}", e.getMessage());
            return Map.of();
        }
    }

    private Map<UUID, List<VenueDtos.Category>> categoriesOf(List<UUID> ids) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT pc.partner_id, c.slug, c.name, c.name_kz, c.name_en
                FROM partners.partner_categories pc
                JOIN partners.categories c ON c.slug = pc.category_slug
                WHERE pc.partner_id IN (:ids)
                ORDER BY c.sort_order, c.slug
                """).setParameter("ids", ids).getResultList();
        Map<UUID, List<VenueDtos.Category>> out = new HashMap<>();
        for (Object[] r : rows) {
            UUID pid = r[0] instanceof UUID u ? u : UUID.fromString(r[0].toString());
            out.computeIfAbsent(pid, k -> new ArrayList<>()).add(new VenueDtos.Category((String) r[1],
                    Map.of("ru", n(r[2]), "kz", n(r[3]), "en", n(r[4]))));
        }
        return out;
    }

    /** «Открыто до 22:00», «Закрыто · откроется в 08:00», «Сегодня выходной». */
    static String openStatusText(boolean open, List<AvailabilityRepos.HoursRepo.HoursRow> week) {
        ZonedDateTime now = ZonedDateTime.now(KZ);
        int today = now.getDayOfWeek().getValue();
        var todayRow = week.stream().filter(r -> r.getDayOfWeek() == today).findFirst().orElse(null);
        if (open) {
            if (todayRow != null && todayRow.getCloseTime() != null) {
                String close = todayRow.getCloseTime();
                return "24:00".equals(close) || "00:00".equals(close) ? "Открыто до полуночи" : "Открыто до " + close;
            }
            return "Открыто";
        }
        if (todayRow != null && todayRow.getWorking() && todayRow.getOpenTime() != null) {
            String nowHhMm = now.toLocalTime().toString().substring(0, 5);
            if (nowHhMm.compareTo(todayRow.getOpenTime()) < 0) {
                return "Закрыто · откроется в " + todayRow.getOpenTime();
            }
        }
        for (int i = 1; i <= 7; i++) {
            int day = (today - 1 + i) % 7 + 1;
            var row = week.stream().filter(r -> r.getDayOfWeek() == day).findFirst().orElse(null);
            if (row != null && row.getWorking() && row.getOpenTime() != null) {
                String when = i == 1 ? "завтра" : DAY_NAMES[day - 1].toLowerCase();
                return "Закрыто · откроется " + when + " в " + row.getOpenTime();
            }
        }
        return week.isEmpty() ? "Закрыто" : "Сегодня выходной";
    }

    /** «Пн-Вс: 09:00-24:00». */
    static String summarize(List<AvailabilityRepos.HoursRepo.HoursRow> week) {
        if (week.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        int i = 0;
        while (i < week.size()) {
            var cur = week.get(i);
            if (!cur.getWorking()) { i++; continue; }
            int j = i;
            while (j + 1 < week.size()
                    && week.get(j + 1).getWorking()
                    && java.util.Objects.equals(week.get(j + 1).getOpenTime(), cur.getOpenTime())
                    && java.util.Objects.equals(week.get(j + 1).getCloseTime(), cur.getCloseTime())
                    && week.get(j + 1).getDayOfWeek() == week.get(j).getDayOfWeek() + 1) {
                j++;
            }
            String from = DAY_NAMES[Math.floorMod(cur.getDayOfWeek() - 1, 7)];
            String to = DAY_NAMES[Math.floorMod(week.get(j).getDayOfWeek() - 1, 7)];
            parts.add((i == j ? from : from + "-" + to) + ": " + cur.getOpenTime() + "-" + cur.getCloseTime());
            i = j + 1;
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    static double haversine(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    private static String n(Object o) { return o == null ? "" : o.toString(); }
}
