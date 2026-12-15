package kz.foodsave.notificationservice.peak;

import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.application.PartnerExposureRestrictions;
import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.notificationservice.domain.UserDevice;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Подборка в пик: один пуш на окно (обед, вечер) каждому, кому есть что
 * предложить, — вместо пуша на каждый выложенный бокс.
 *
 * <p>Кому: у кого есть активное устройство FoodSave и сейчас есть боксы рядом с его
 * зоной «Уведомить меня», либо — если зоны нет — в 3 км от последнего известного
 * местоположения (настройка «Рядом»), либо в его избранном (настройка «Избранное»).
 * Что: лучший по {@link PeakDigestPlanner} бокс и «ещё N рядом». Отправка идёт
 * через {@link NotificationService#send} маркетинговым шаблоном — там же
 * лимит 2 в сутки, 4 часа между пушами и тихие часы 21:00–09:00.</p>
 */
@Service
public class PeakDigestService {

    private static final Logger log = LoggerFactory.getLogger(PeakDigestService.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    /** Тот же ключ, что у пуша «любимое заведение выставило боксы»: одно заведение — раз в сутки. */
    static final String FAVORITE_COOLDOWN = "notify:favorite:";
    static final String NEARBY_COOLDOWN = "notify:nearby:";
    static final Duration VENUE_COOLDOWN = Duration.ofHours(24);
    /** Человек получает подборку окна не больше раза в день, даже если окно запустили повторно. */
    static final Duration SENT_MARK_TTL = Duration.ofHours(20);
    /** Радиус «рядом» для тех, кто не настраивал зону: боксы не дальше 3 км от последнего местоположения. */
    static final double DEFAULT_RADIUS_M = 3000;

    private final NotificationService notifications;
    private final NeighbourClients neighbours;
    private final PeakDigestClients clients;
    private final PartnerExposureRestrictions exposure;
    private final Repos.UserDeviceRepo devices;
    private final StringRedisTemplate redis;
    private final PeakDigestConfig config;

    public PeakDigestService(NotificationService notifications, NeighbourClients neighbours,
                             PeakDigestClients clients, PartnerExposureRestrictions exposure,
                             Repos.UserDeviceRepo devices, StringRedisTemplate redis, PeakDigestConfig config) {
        this.notifications = notifications;
        this.neighbours = neighbours;
        this.clients = clients;
        this.exposure = exposure;
        this.devices = devices;
        this.redis = redis;
        this.config = config;
    }

    public record RunReport(PeakWindow window, int offers, int audience, int eligible, int planned,
                            int sent, int suppressed, int failed) {}

    public RunReport run(PeakWindow window) {
        Instant now = Instant.now();
        String day = now.atZone(KZ).toLocalDate().toString();

        List<PeakDigestPlanner.Offer> offers = neighbours.liveOffers().stream()
                .map(PeakDigestService::toOffer)
                .filter(o -> PeakDigestPlanner.available(o, now, config.minLead()))
                .filter(o -> !restricted(o.partnerId()))
                .toList();
        if (offers.isEmpty()) {
            log.info("PEAK_DIGEST campaign={} no live offers", window.campaign());
            return new RunReport(window, 0, 0, 0, 0, 0, 0, 0);
        }

        // Кто подписан на зону вокруг заведения и кто добавил его в избранное.
        Map<UUID, Map<String, Double>> zones = new HashMap<>();
        Map<UUID, Set<String>> favorites = new HashMap<>();
        for (String pid : new LinkedHashSet<>(offers.stream().map(PeakDigestPlanner.Offer::partnerId).toList())) {
            for (var s : neighbours.zoneSubscribers(pid)) {
                UUID u = parse(s.getUserId());
                if (u != null) zones.computeIfAbsent(u, k -> new HashMap<>()).merge(pid, s.getDistanceMeters(), Math::min);
            }
            for (UUID u : neighbours.partnerFavoriters(pid)) {
                favorites.computeIfAbsent(u, k -> new HashSet<>()).add(pid);
            }
        }

        // Только те, у кого есть живое устройство покупателя: остальным пуш не дойдёт,
        // а строки во входящих подборка не стоит.
        Map<UUID, String> localeByUser = new HashMap<>();
        for (UserDevice d : devices.findByAppContextAndActiveTrue("CUSTOMER")) {
            localeByUser.putIfAbsent(d.getUserId(), d.getLocale());
        }
        // Аудитория — все, у кого стоит приложение: подписка на зону «Уведомить меня» больше
        // не обязательна. Кому есть что предложить, решается ниже: зона, избранное или
        // боксы рядом с последним известным местоположением.
        Set<UUID> audience = new LinkedHashSet<>(localeByUser.keySet());

        // Настройки — по одному запросу на человека; дальше работаем только с теми, кому можно.
        LocalTime local = now.atZone(KZ).toLocalTime();
        Map<UUID, UserPreferencesResponse> prefs = new LinkedHashMap<>();
        for (UUID u : audience) {
            Optional<UserPreferencesResponse> p = neighbours.preferences(u);
            if (p.isEmpty()) continue;   // не узнали настройки — не шлём
            boolean geo = geoAllowed(p.get(), local);
            boolean fav = favoriteAllowed(p.get(), local);
            // Зоны нет, но местоположение известно — «зоной» считаем круг вокруг него.
            if (geo && !zones.containsKey(u) && p.get().getHasLocation()) {
                Map<String, Double> nearby = nearbyPartners(p.get().getLatitude(), p.get().getLongitude(),
                        offers, DEFAULT_RADIUS_M);
                if (!nearby.isEmpty()) zones.put(u, nearby);
            }
            if ((geo && zones.containsKey(u)) || (fav && favorites.containsKey(u))) prefs.put(u, p.get());
        }

        Map<UUID, PeakDigestClients.History> history = clients.orderHistory(prefs.keySet());
        List<String> pastBoxes = new ArrayList<>();
        history.values().forEach(h -> pastBoxes.addAll(h.recentBoxIds()));
        Map<String, Set<String>> boxCats = pastBoxes.isEmpty() ? Map.of() : clients.boxCategories(pastBoxes);

        int planned = 0, sent = 0, suppressed = 0, failed = 0;
        for (var e : prefs.entrySet()) {
            UUID u = e.getKey();
            UserPreferencesResponse p = e.getValue();
            String sentKey = "peak:digest:sent:" + window.campaign() + ":" + day + ":" + u;
            if (Boolean.TRUE.equals(redis.hasKey(sentKey))) continue;

            PeakDigestClients.History h = history.getOrDefault(u, PeakDigestClients.History.EMPTY);
            Set<String> cats = new HashSet<>(p.getCategoriesList());
            h.recentBoxIds().forEach(b -> cats.addAll(boxCats.getOrDefault(b, Set.of())));
            Map<String, Double> zone = zones.getOrDefault(u, Map.of());
            Set<String> fav = favorites.getOrDefault(u, Set.of());

            PeakDigestPlanner.Audience a = new PeakDigestPlanner.Audience(u, localeByUser.get(u),
                    geoAllowed(p, local), favoriteAllowed(p, local), zone, fav, h.partners(), cats,
                    p.getHasLocation() ? p.getLatitude() : null, p.getHasLocation() ? p.getLongitude() : null,
                    cooled(u, zone.keySet(), fav));
            Optional<PeakDigestPlanner.Digest> digest = PeakDigestPlanner.plan(a, offers, now, config.minLead(), window);
            if (digest.isEmpty()) continue;
            planned++;

            PeakDigestPlanner.Digest d = digest.get();
            NotificationService.Result r;
            try {
                r = notifications.send(Channel.PUSH, u, window.templateId(), d.params(),
                        PeakDigestPlanner.normalizeLocale(a.locale()), null,
                        d.deepLink(), true);
            } catch (Exception ex) {
                failed++;
                log.warn("PEAK_DIGEST campaign={} user={} send error: {}", window.campaign(), u, ex.getMessage());
                continue;
            }
            boolean delivered = r.success() && r.error() == null;
            if (delivered) {
                sent++;
                redis.opsForValue().set(sentKey, "1", SENT_MARK_TTL);
                // Назвали заведение — сегодня о нём больше не пишем ни подборкой, ни «снова выставил боксы».
                String pid = d.top().offer().partnerId();
                redis.opsForValue().set(FAVORITE_COOLDOWN + u + ":" + pid, "1", VENUE_COOLDOWN);
                redis.opsForValue().set(NEARBY_COOLDOWN + u + ":" + pid, "1", VENUE_COOLDOWN);
            } else if (r.success()) {
                suppressed++;   // лимит частоты маркетинга или тихие часы
            } else {
                failed++;
            }
            // Строка на отправку: по campaign её сводят с push_opened и покупками из приложения.
            log.info("PEAK_DIGEST campaign={} user={} box={} partner={} reason={} score={} candidates={} link={} result={}",
                    window.campaign(), u, d.top().offer().boxId(), d.top().offer().partnerId(), d.top().reason(),
                    Math.round(d.top().score()), d.others() + 1, d.deepLink(),
                    delivered ? "SENT" : r.success() ? "SUPPRESSED: " + r.error() : "FAILED: " + r.error());
        }
        RunReport report = new RunReport(window, offers.size(), audience.size(), prefs.size(), planned,
                sent, suppressed, failed);
        log.info("PEAK_DIGEST_RUN campaign={} offers={} audience={} eligible={} planned={} sent={} suppressed={} failed={}",
                window.campaign(), report.offers(), report.audience(), report.eligible(), report.planned(),
                report.sent(), report.suppressed(), report.failed());
        return report;
    }

    /**
     * Заведения с боксами в радиусе от точки → расстояние до ближайшего бокса заведения, м.
     * Для тех, кто не настраивал зону «Уведомить меня», но чьё местоположение известно.
     */
    static Map<String, Double> nearbyPartners(double lat, double lng, List<PeakDigestPlanner.Offer> offers,
                                              double radiusM) {
        Map<String, Double> out = new HashMap<>();
        for (PeakDigestPlanner.Offer o : offers) {
            double m = PeakDigestPlanner.haversine(lat, lng, o.latitude(), o.longitude());
            if (m <= radiusM) out.merge(o.partnerId(), m, Math::min);
        }
        return out;
    }

    /** Гео-часть подборки: пуши, geoPush и не его тихие часы (как у бывшего «нового бокса рядом»). */
    static boolean geoAllowed(UserPreferencesResponse p, LocalTime now) {
        return p.getPush() && p.getGeoPush() && !NeighbourClients.inQuietHours(p, now);
    }

    /** Избранное: пуши и тип «Избранное» включены, не тихие часы. */
    static boolean favoriteAllowed(UserPreferencesResponse p, LocalTime now) {
        return kz.foodsave.notificationservice.application.MarketingPolicy.allowed(p,
                kz.foodsave.notificationservice.application.MarketingPolicy.Category.FAVORITES, now);
    }

    /** О каких заведениях человеку уже писали за сутки (пуш «снова выставил» или прошлая подборка). */
    private Set<String> cooled(UUID user, Set<String> zonePartners, Set<String> favoritePartners) {
        List<String> partners = new ArrayList<>(new LinkedHashSet<>(zonePartners));
        favoritePartners.forEach(pid -> { if (!partners.contains(pid)) partners.add(pid); });
        if (partners.isEmpty()) return Set.of();
        List<String> keys = new ArrayList<>(partners.size() * 2);
        for (String pid : partners) {
            keys.add(FAVORITE_COOLDOWN + user + ":" + pid);
            keys.add(NEARBY_COOLDOWN + user + ":" + pid);
        }
        try {
            List<String> values = redis.opsForValue().multiGet(keys);
            if (values == null) return Set.of();
            Set<String> out = new HashSet<>();
            for (int i = 0; i < partners.size(); i++) {
                if (values.get(2 * i) != null || values.get(2 * i + 1) != null) out.add(partners.get(i));
            }
            return out;
        } catch (Exception e) {
            log.debug("venue cooldown lookup failed for {}: {}", user, e.getMessage());
            return Set.of();
        }
    }

    private boolean restricted(String partnerId) {
        UUID id = parse(partnerId);
        return id == null || exposure.isRestricted(id);
    }

    static PeakDigestPlanner.Offer toOffer(LiveOffer o) {
        Instant start = o.hasPickupWindowStart() && o.getPickupWindowStart().getSeconds() > 0
                ? Instant.ofEpochSecond(o.getPickupWindowStart().getSeconds(), o.getPickupWindowStart().getNanos())
                : null;
        Instant end = Instant.ofEpochSecond(o.getPickupWindowEnd().getSeconds(), o.getPickupWindowEnd().getNanos());
        return new PeakDigestPlanner.Offer(o.getBoxId(), o.getPartnerId(), o.getPartnerName(), o.getTitle(),
                o.getPriceCents(), o.getOriginalPriceCents(), start, end, o.getLatitude(), o.getLongitude(),
                Set.copyOf(o.getFoodCategoriesList()));
    }

    private static UUID parse(String s) {
        try { return s == null || s.isBlank() ? null : UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
    }
}
