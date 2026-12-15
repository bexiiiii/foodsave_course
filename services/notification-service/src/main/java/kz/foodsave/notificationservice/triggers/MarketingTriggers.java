package kz.foodsave.notificationservice.triggers;

import kz.foodsave.notificationservice.application.MarketingGuard;
import kz.foodsave.notificationservice.application.MarketingPolicy.Category;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.application.PartnerExposureRestrictions;
import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.notificationservice.peak.PeakDigestClients;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Маркетинговые пуши по событиям жизни покупателя: брошенная корзина, отзыв после
 * выдачи, повтор заказа, возврат на 0 / 7 / 14 / 30 день, подборка к привычному часу.
 *
 * <p>Когда повод наступил, считает analytics-service (там события приложения и заказы)
 * и присылает событие; здесь — проверка, что повод ещё в силе (бокс в продаже, окно не
 * прошло), выбор конкретного бокса и отправка. Настройки человека, тихие часы, лимит
 * частоты и контрольную группу проверяет {@link NotificationService#send}.</p>
 *
 * <p>Каждый метод возвращает исход строкой — для журнала и тестов: SENT либо причина,
 * почему пуш не ушёл.</p>
 */
@Service
public class MarketingTriggers {

    private static final Logger log = LoggerFactory.getLogger(MarketingTriggers.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    public static final String SENT = "SENT";
    public static final String NO_OFFER = "no box on sale to offer";
    public static final String NOT_ALLOWED = "switched off by the user";
    public static final String ALREADY = "already sent";

    private final NotificationService notifications;
    private final NeighbourClients neighbours;
    private final PeakDigestClients clients;
    private final PartnerExposureRestrictions exposure;
    private final StringRedisTemplate redis;

    public MarketingTriggers(NotificationService notifications, NeighbourClients neighbours,
                             PeakDigestClients clients, PartnerExposureRestrictions exposure,
                             StringRedisTemplate redis) {
        this.notifications = notifications;
        this.neighbours = neighbours;
        this.clients = clients;
        this.exposure = exposure;
        this.redis = redis;
    }

    /** Событие от analytics-service: type + поля повода. */
    public String handle(String type, Map<String, Object> p) {
        UUID customer = uuid(p.get("customerId"));
        if (type == null || customer == null) return "bad event";
        return switch (type) {
            case "CART_ABANDONED" -> cartAbandoned(customer, str(p.get("boxId")));
            case "REVIEW_REQUEST" -> reviewRequest(customer, str(p.get("orderId")), str(p.get("boxId")),
                    str(p.get("partnerId")));
            case "REORDER" -> reorder(customer, str(p.get("orderId")), str(p.get("boxId")), str(p.get("partnerId")));
            case "HABIT_HOUR" -> habitHour(customer);
            default -> "unknown trigger " + type;
        };
    }

    /**
     * Положил бокс в корзину и не заказал. Не шлём, если бокс распродан или окно выдачи
     * заканчивается; то, что заказ не сделан, проверил analytics-service.
     */
    public String cartAbandoned(UUID anyUserId, String boxId) {
        NeighbourClients.Recipient to = neighbours.marketingRecipient(anyUserId);
        if (!to.allows(Category.PROMO)) return NOT_ALLOWED;
        Instant now = Instant.now();
        Optional<LiveOffer> offer = OfferPicker.byBox(neighbours.liveOffers(), boxId, now);
        if (offer.isEmpty()) return NO_OFFER;
        // Одно напоминание о корзине в день, даже если в ней побывало три бокса.
        return once("notify:cart:" + to.userId(), Duration.ofHours(20), () ->
                sendOffer(to.userId(), "CART_REMINDER", offer.get(), "cart_reminder", now));
    }

    /** Через час после выдачи — просьба оценить заказ. */
    public String reviewRequest(UUID anyUserId, String orderId, String boxId, String partnerId) {
        if (orderId == null || orderId.isBlank()) return "bad event";
        NeighbourClients.Recipient to = neighbours.marketingRecipient(anyUserId);
        if (!to.allows(Category.PROMO)) return NOT_ALLOWED;
        return once("notify:review:" + orderId, Duration.ofDays(30), () -> {
            String locale = notifications.customerLocale(to.userId());
            Map<String, String> params = new HashMap<>();
            params.put("boxTitle", clients.boxTitle(boxId).orElse("en".equals(locale) ? "your box" : "бокс"));
            String partner = neighbours.partnerName(partnerId);
            params.put("partnerName", partner == null ? "FoodSave" : partner);
            return notifications.send(Channel.PUSH, to.userId(), "REVIEW_REQUEST", params, locale, null,
                    "foodsave://orders/" + orderId + "?campaign=review_request", true);
        });
    }

    /**
     * Через 2–3 дня после выдачи — «повторить»: тот же бокс, если он в продаже, иначе
     * другой бокс того же заведения. Нечего предложить — не шлём (событие придёт ещё раз).
     */
    public String reorder(UUID anyUserId, String orderId, String boxId, String partnerId) {
        if (orderId == null || orderId.isBlank()) return "bad event";
        NeighbourClients.Recipient to = neighbours.marketingRecipient(anyUserId);
        if (!to.allows(Category.PROMO)) return NOT_ALLOWED;
        if (restricted(partnerId)) return NO_OFFER;
        Instant now = Instant.now();
        List<LiveOffer> offers = neighbours.liveOffers();
        Optional<LiveOffer> offer = OfferPicker.byBox(offers, boxId, now)
                .or(() -> OfferPicker.byPartner(offers, partnerId, now));
        if (offer.isEmpty()) return NO_OFFER;
        return once("notify:reorder:" + orderId, Duration.ofDays(30), () ->
                sendOffer(to.userId(), "REORDER_SUGGESTION", offer.get(), "reorder", now));
    }

    /** Подборка к привычному часу заказов человека — вместо общего времени 11:30 / 18:00. */
    public String habitHour(UUID anyUserId) {
        NeighbourClients.Recipient to = neighbours.marketingRecipient(anyUserId);
        if (!to.allows(Category.NEARBY)) return NOT_ALLOWED;
        Instant now = Instant.now();
        Optional<LiveOffer> offer = bestFor(to, now);
        if (offer.isEmpty()) return NO_OFFER;
        LocalDate day = now.atZone(KZ).toLocalDate();
        return once("notify:habit:" + to.userId() + ":" + day, Duration.ofHours(20), () ->
                sendOffer(to.userId(), "PEAK_DIGEST_HABIT", offer.get(), "habit_hour", now));
    }

    /**
     * Возврат: «день 0» (зарегистрировался и не купил) и 7 / 14 / 30 дней после последнего
     * заказа. Для 7 / 14 / 30 в пуше конкретный бокс рядом и цена; нет подходящего бокса —
     * не шлём, событие придёт ещё два дня подряд.
     */
    public String reactivation(String trigger, UUID anyUserId) {
        if (trigger == null || trigger.isBlank()) return "bad event";
        NeighbourClients.Recipient to = neighbours.marketingRecipient(anyUserId);
        if (!to.allows(Category.PROMO)) return NOT_ALLOWED;
        String campaign = trigger.toLowerCase(Locale.ROOT);
        String key = "notify:reactivation:" + trigger + ":" + to.userId();
        if ("DAY0_NO_PURCHASE".equals(trigger)) {
            return once(key, Duration.ofDays(10), () -> notifications.send(Channel.PUSH, to.userId(), trigger,
                    Map.of(), null, null, "foodsave://home?campaign=" + campaign, true));
        }
        Instant now = Instant.now();
        Optional<LiveOffer> offer = bestFor(to, now);
        if (offer.isEmpty()) return NO_OFFER;
        return once(key, Duration.ofDays(10), () -> sendOffer(to.userId(), trigger, offer.get(), campaign, now));
    }

    /** Лучший бокс для человека: его прошлые заведения, затем ближе и дешевле. */
    private Optional<LiveOffer> bestFor(NeighbourClients.Recipient to, Instant now) {
        List<LiveOffer> offers = OfferPicker.onlyAvailable(neighbours.liveOffers(), now);
        if (offers.isEmpty()) return Optional.empty();
        Set<String> excluded = new HashSet<>();
        for (LiveOffer o : offers) if (restricted(o.getPartnerId())) excluded.add(o.getPartnerId());
        UserPreferencesResponse p = to.prefs().orElse(null);
        Double lat = p != null && p.getHasLocation() ? p.getLatitude() : null;
        Double lng = p != null && p.getHasLocation() ? p.getLongitude() : null;
        Map<String, Integer> ordered = clients.orderHistory(List.of(to.userId()))
                .getOrDefault(to.userId(), PeakDigestClients.History.EMPTY).partners();
        return OfferPicker.best(offers, lat, lng, ordered, excluded, now);
    }

    private NotificationService.Result sendOffer(UUID user, String template, LiveOffer offer, String campaign,
                                                 Instant now) {
        String locale = notifications.customerLocale(user);
        return notifications.send(Channel.PUSH, user, template, OfferPicker.params(offer, now, locale), locale, null,
                "foodsave://box/" + offer.getBoxId() + "?campaign=" + campaign, true);
    }

    /**
     * Отправить не больше одного раза за {@code ttl}. Ключ остаётся, только если пуш ушёл
     * или человек в контрольной группе (для него «не получил» — окончательный исход);
     * срезал лимит или не дошло — ключ снимаем, повод сработает при следующем событии.
     */
    private String once(String key, Duration ttl, java.util.function.Supplier<NotificationService.Result> send) {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", ttl))) return ALREADY;
        NotificationService.Result r;
        try {
            r = send.get();
        } catch (RuntimeException e) {
            redis.delete(key);
            throw e;
        }
        String outcome = outcome(r);
        if (!isFinal(r)) redis.delete(key);
        return outcome;
    }

    public static boolean isFinal(NotificationService.Result r) {
        return (r.success() && r.error() == null) || MarketingGuard.CONTROL_GROUP.equals(r.error());
    }

    public static String outcome(NotificationService.Result r) {
        return r.success() && r.error() == null ? SENT : r.error();
    }

    private boolean restricted(String partnerId) {
        UUID id = uuid(partnerId);
        return id != null && exposure.isRestricted(id);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static UUID uuid(Object o) {
        try {
            return o == null || o.toString().isBlank() ? null : UUID.fromString(o.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
