package kz.foodsave.notificationservice.triggers;

import kz.foodsave.notificationservice.peak.PeakDigestPlanner;
import kz.foodsave.proto.box.LiveOffer;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Какой конкретный бокс назвать в пуше: «мы скучаем» никто не открывает,
 * «Плов-бокс за 1 260 ₸ в «Навате» до 21:00» — открывают.
 */
public final class OfferPicker {

    /** Бокс называем, только если до конца окна выдачи больше этого — иначе человек не успеет. */
    public static final Duration MIN_LEAD = Duration.ofMinutes(45);
    /** Дальше этого от последнего местоположения человека бокс не предлагаем. */
    static final double MAX_DISTANCE_M = 7000;

    private OfferPicker() {}

    static Instant end(LiveOffer o) {
        return Instant.ofEpochSecond(o.getPickupWindowEnd().getSeconds(), o.getPickupWindowEnd().getNanos());
    }

    static Instant start(LiveOffer o) {
        return o.hasPickupWindowStart() && o.getPickupWindowStart().getSeconds() > 0
                ? Instant.ofEpochSecond(o.getPickupWindowStart().getSeconds(), o.getPickupWindowStart().getNanos())
                : null;
    }

    /** Бокс ещё можно купить и успеть забрать. */
    public static boolean available(LiveOffer o, Instant now) {
        return o.getQuantityAvailable() > 0 && end(o).isAfter(now.plus(MIN_LEAD));
    }

    /** Тот самый бокс, если он ещё в продаже. */
    public static Optional<LiveOffer> byBox(Collection<LiveOffer> offers, String boxId, Instant now) {
        if (boxId == null || boxId.isBlank()) return Optional.empty();
        return offers.stream().filter(o -> boxId.equals(o.getBoxId()) && available(o, now)).findFirst();
    }

    /** Лучший по скидке бокс заведения, который сейчас в продаже. */
    public static Optional<LiveOffer> byPartner(Collection<LiveOffer> offers, String partnerId, Instant now) {
        if (partnerId == null || partnerId.isBlank()) return Optional.empty();
        return offers.stream().filter(o -> partnerId.equals(o.getPartnerId()) && available(o, now))
                .max(Comparator.comparingDouble(OfferPicker::discount));
    }

    /**
     * Лучший бокс для человека: сначала заведения, где он уже покупал, затем ближе и
     * с большей скидкой. Если местоположение известно — не дальше {@link #MAX_DISTANCE_M}.
     *
     * @param lat,lng        последнее местоположение или null
     * @param orderedPartners заведения из истории заказов → число заказов
     * @param exclude        заведения, которые предлагать нельзя (ограничение показа)
     */
    public static Optional<LiveOffer> best(Collection<LiveOffer> offers, Double lat, Double lng,
                                           Map<String, Integer> orderedPartners, Set<String> exclude, Instant now) {
        Map<String, Double> score = new HashMap<>();
        for (LiveOffer o : offers) {
            if (!available(o, now) || exclude.contains(o.getPartnerId())) continue;
            double s = discount(o) * 100;                                   // 0..100
            int past = orderedPartners.getOrDefault(o.getPartnerId(), 0);
            if (past > 0) s += 200 + Math.min(past, 5) * 10;
            if (lat != null && lng != null) {
                double m = PeakDigestPlanner.haversine(lat, lng, o.getLatitude(), o.getLongitude());
                if (m > MAX_DISTANCE_M && past == 0) continue;
                s += Math.max(0, 100 - m / 50.0);                           // 0 м → +100, 5 км → 0
            }
            score.put(o.getBoxId(), s);
        }
        return offers.stream().filter(o -> score.containsKey(o.getBoxId()))
                .max(Comparator.<LiveOffer>comparingDouble(o -> score.get(o.getBoxId()))
                        .thenComparing(LiveOffer::getBoxId));
    }

    static double discount(LiveOffer o) {
        if (o.getOriginalPriceCents() <= 0 || o.getPriceCents() >= o.getOriginalPriceCents()) return 0;
        return 1.0 - (double) o.getPriceCents() / o.getOriginalPriceCents();
    }

    /** Параметры текста: заведение, бокс, цена, «до 21:00», сколько осталось. */
    public static Map<String, String> params(LiveOffer o, Instant now, String locale) {
        Map<String, String> p = new HashMap<>();
        p.put("partnerName", o.getPartnerName().isBlank() ? "FoodSave" : o.getPartnerName().trim());
        p.put("boxTitle", o.getTitle().isBlank() ? ("en".equals(locale) ? "a surprise box" : "бокс") : o.getTitle().trim());
        p.put("price", PeakDigestPlanner.money(o.getPriceCents()));
        p.put("pickupUntil", PeakDigestPlanner.pickupUntil(start(o), end(o), now, locale));
        p.put("left", String.valueOf(o.getQuantityAvailable()));
        p.put("moreText", "");
        return p;
    }

    public static List<LiveOffer> onlyAvailable(Collection<LiveOffer> offers, Instant now) {
        return offers.stream().filter(o -> available(o, now)).toList();
    }
}
