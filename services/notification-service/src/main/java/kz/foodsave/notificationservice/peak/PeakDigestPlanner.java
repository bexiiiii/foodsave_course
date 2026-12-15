package kz.foodsave.notificationservice.peak;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Подборка в пик без побочных эффектов: кому можно, какие боксы подходят,
 * какой из них лучший и что написать. Всё, что ходит в сеть и Redis, —
 * в {@link PeakDigestService}; здесь только данные, поэтому всё покрыто тестами.
 *
 * <p>Очки складываются по ярусам так, что старший ярус всегда перевешивает
 * сумму младших: избранное &gt; заказывал здесь раньше &gt; любимые категории
 * &gt; расстояние &gt; скидка и цена.</p>
 */
public final class PeakDigestPlanner {

    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    static final double FAVORITE = 10_000;
    static final double ORDERED = 1_000;
    /** +20 за каждый прошлый заказ в заведении, не больше пяти: 1 000…1 100. */
    static final double ORDERED_PER_ORDER = 20;
    static final int ORDERED_MAX_COUNT = 5;
    /** За каждую совпавшую категорию, не больше двух: 0…200. */
    static final double CATEGORY = 100;
    static final int CATEGORY_MAX_MATCHES = 2;
    /** Ближе — больше: 60 у порога, 0 от {@link #DISTANCE_ZERO_M} и дальше. */
    static final double DISTANCE_MAX = 60;
    static final double DISTANCE_ZERO_M = 5_000;
    /** Скидка 0…100 % → 0…30 очков. */
    static final double DISCOUNT_MAX = 30;
    /** Дешевле — чуть выше: 0…5 очков, от 5 000 ₸ и дороже — 0. */
    static final double PRICE_MAX = 5;
    static final long PRICE_ZERO_CENTS = 5_000_00;

    private PeakDigestPlanner() {}

    /** Живой бокс из box-service в том виде, который нужен подборке. */
    public record Offer(String boxId, String partnerId, String partnerName, String title,
                        long priceCents, long originalPriceCents, Instant windowStart, Instant windowEnd,
                        double latitude, double longitude, Set<String> categories) {}

    /**
     * Всё, что известно о покупателе к моменту подборки.
     *
     * @param geoAllowed      пуши включены, geoPush включён, не его тихие часы — можно боксы из зоны
     * @param favoriteAllowed пуши и реклама включены, не тихие часы — можно боксы избранных заведений
     * @param zonePartners    заведения в его зонах «Уведомить меня» → расстояние от центра зоны, м
     * @param orderedPartners где брал боксы раньше → сколько раз
     * @param categories      любимые категории (профиль + категории прошлых заказов)
     * @param latitude        последняя точка или null
     * @param cooledPartners  о ком уже писали за последние 24 часа — не повторяем
     */
    public record Audience(UUID userId, String locale, boolean geoAllowed, boolean favoriteAllowed,
                           Map<String, Double> zonePartners, Set<String> favoritePartners,
                           Map<String, Integer> orderedPartners, Set<String> categories,
                           Double latitude, Double longitude, Set<String> cooledPartners) {}

    public enum Reason { FAVORITE, ORDERED_BEFORE, CATEGORY, NEARBY }

    public record Scored(Offer offer, double score, Reason reason, Double distanceM) {}

    /** Готовый пуш: лучший бокс, сколько ещё подходит, параметры шаблона и ссылка. */
    public record Digest(Scored top, int others, Map<String, String> params, String deepLink) {}

    // ───────────────────────────── отбор ─────────────────────────────

    /** Можно ли вообще слать этому человеку подборку: хоть один источник разрешён и не пуст. */
    public static boolean eligible(Audience a) {
        return (a.geoAllowed() && !a.zonePartners().isEmpty())
                || (a.favoriteAllowed() && !a.favoritePartners().isEmpty());
    }

    /** Бокс ещё успеют забрать: окно выдачи кончается позже, чем через {@code minLead}. */
    public static boolean available(Offer o, Instant now, Duration minLead) {
        return o.windowEnd() != null && o.windowEnd().isAfter(now.plus(minLead));
    }

    /**
     * Боксы, о которых человеку можно написать: из его зоны (если разрешены гео-пуши)
     * или из избранного (если разрешена реклама), окно не кончается в ближайшие
     * {@code minLead}, о заведении сегодня ещё не писали.
     */
    public static List<Scored> candidates(Audience a, Collection<Offer> offers, Instant now, Duration minLead) {
        return offers.stream()
                .filter(o -> available(o, now, minLead))
                .filter(o -> !a.cooledPartners().contains(o.partnerId()))
                .filter(o -> (a.geoAllowed() && a.zonePartners().containsKey(o.partnerId()))
                        || (a.favoriteAllowed() && a.favoritePartners().contains(o.partnerId())))
                .map(o -> score(a, o))
                .sorted(BEST_FIRST)
                .toList();
    }

    /** По очкам, при равенстве — у кого окно кончается раньше (горит), затем по id для стабильности. */
    static final Comparator<Scored> BEST_FIRST = Comparator.comparingDouble(Scored::score).reversed()
            .thenComparing(s -> s.offer().windowEnd())
            .thenComparing(s -> s.offer().boxId());

    // ───────────────────────────── очки ─────────────────────────────

    public static Scored score(Audience a, Offer o) {
        double score = 0;
        Reason reason = Reason.NEARBY;
        String pid = o.partnerId();
        if (a.favoritePartners().contains(pid)) {
            score += FAVORITE;
            reason = Reason.FAVORITE;
        }
        int orders = a.orderedPartners().getOrDefault(pid, 0);
        if (orders > 0) {
            score += ORDERED + ORDERED_PER_ORDER * Math.min(orders, ORDERED_MAX_COUNT);
            if (reason == Reason.NEARBY) reason = Reason.ORDERED_BEFORE;
        }
        long matches = o.categories().stream().filter(a.categories()::contains).distinct().count();
        if (matches > 0) {
            score += CATEGORY * Math.min(matches, CATEGORY_MAX_MATCHES);
            if (reason == Reason.NEARBY) reason = Reason.CATEGORY;
        }
        Double distance = distanceM(a, o);
        score += distancePoints(distance);
        score += DISCOUNT_MAX * discount(o) / 100.0;
        score += PRICE_MAX * Math.max(0.0, 1.0 - (double) Math.max(o.priceCents(), 0) / PRICE_ZERO_CENTS);
        return new Scored(o, score, reason, distance);
    }

    /** Расстояние до заведения: от центра его зоны, иначе от последней точки, иначе неизвестно. */
    static Double distanceM(Audience a, Offer o) {
        Double zone = a.zonePartners().get(o.partnerId());
        if (zone != null) return zone;
        if (a.latitude() != null && a.longitude() != null) {
            return haversine(a.latitude(), a.longitude(), o.latitude(), o.longitude());
        }
        return null;
    }

    static double distancePoints(Double meters) {
        if (meters == null) return 0;
        return DISTANCE_MAX * Math.max(0.0, 1.0 - meters / DISTANCE_ZERO_M);
    }

    /** Скидка в процентах, 0 — если цены «до» нет. */
    static double discount(Offer o) {
        long orig = o.originalPriceCents(), price = o.priceCents();
        return orig > price && orig > 0 ? (1.0 - (double) price / orig) * 100.0 : 0.0;
    }

    public static double haversine(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(h));
    }

    // ───────────────────────────── пуш ─────────────────────────────

    /**
     * Один пуш на окно: лучший бокс по имени и «ещё N рядом». Один подходящий
     * бокс — ссылка на него, несколько — на карту. campaign в ссылке — чтобы
     * открытие и покупку можно было привязать к подборке.
     */
    public static Optional<Digest> plan(Audience a, Collection<Offer> offers, Instant now, Duration minLead,
                                        PeakWindow window) {
        if (!eligible(a)) return Optional.empty();
        List<Scored> list = candidates(a, offers, now, minLead);
        if (list.isEmpty()) return Optional.empty();
        Scored top = list.get(0);
        int others = list.size() - 1;
        String locale = normalizeLocale(a.locale());
        Offer o = top.offer();
        Map<String, String> p = new HashMap<>();
        p.put("partnerName", o.partnerName() == null || o.partnerName().isBlank() ? "FoodSave" : o.partnerName().trim());
        p.put("boxTitle", o.title() == null || o.title().isBlank() ? boxWord(locale) : o.title().trim());
        p.put("price", money(o.priceCents()));
        p.put("pickupUntil", pickupUntil(o.windowStart(), o.windowEnd(), now, locale));
        p.put("moreText", moreText(others, locale));
        p.put("distance", top.distanceM() == null ? "" : distanceText(top.distanceM()));
        String link = others == 0
                ? "foodsave://box/" + o.boxId() + "?campaign=" + window.campaign()
                : "foodsave://map?campaign=" + window.campaign();
        return Optional.of(new Digest(top, others, p, link));
    }

    static String normalizeLocale(String locale) {
        if (locale == null || locale.isBlank()) return "ru";
        String l = locale.trim().toLowerCase();
        if (l.startsWith("kk") || l.startsWith("kz")) return "kz";
        if (l.startsWith("en")) return "en";
        return "ru";
    }

    private static String boxWord(String locale) {
        return "en".equals(locale) ? "a surprise box" : "бокс";
    }

    /** «до 21:00» или «с 19:00 до 21:00», если окно ещё не началось. */
    public static String pickupUntil(Instant start, Instant end, Instant now, String locale) {
        String until = HH_MM.format(end.atZone(KZ));
        boolean upcoming = start != null && start.isAfter(now);
        String from = upcoming ? HH_MM.format(start.atZone(KZ)) : null;
        return switch (locale) {
            case "en" -> upcoming ? "from " + from + " to " + until : "until " + until;
            case "kz" -> upcoming ? from + "–" + until : until + " дейін";
            default -> upcoming ? "с " + from + " до " + until : "до " + until;
        };
    }

    /** « · ещё 2 рядом»; пусто, если бокс один. */
    static String moreText(int others, String locale) {
        if (others <= 0) return "";
        return switch (locale) {
            case "en" -> " · " + others + " more nearby";
            case "kz" -> " · жақын маңда тағы " + others;
            default -> " · ещё " + others + " рядом";
        };
    }

    /** «1 260» — тенге с разрядами. */
    public static String money(long cents) {
        String s = Long.toString(Math.round(cents / 100.0));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) out.append(' ');
            out.append(s.charAt(i));
        }
        return out.toString();
    }

    static String distanceText(double m) {
        if (m < 1000) return Math.max(50, Math.round(m / 50.0) * 50) + " м";
        return String.format(java.util.Locale.ROOT, "%.1f км", m / 1000.0).replace('.', ',');
    }
}
