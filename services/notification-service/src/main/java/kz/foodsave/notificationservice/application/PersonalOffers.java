package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Персональная рассылка: каждому покупателю — свой бокс и свой текст.
 *
 * <p>Бокс выбирается так: в избранном заведении (самая большая скидка) →
 * ближайший к последней точке человека в радиусе {@value #NEAR_M} м → самый
 * выгодный по городу. Текст — из рассылки с подстановками {@code {name} {box}
 * {venue} {price} {discount} {distance} {until}}, а если заголовок пуст — готовый
 * вариант «Айгерим, Панини с индейкой за 356 ₸».</p>
 *
 * <p>Это реклама, поэтому пуш уходит только тем, кто не выключил пуши и
 * рекламные уведомления и у кого сейчас не тихие часы. Во входящие — всем.</p>
 */
@Component
public class PersonalOffers {

    public static final String AUDIENCE = "ALL_CUSTOMERS_PERSONAL";
    static final int NEAR_M = 7_000;
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    private final NeighbourClients neighbours;
    private final PartnerExposureRestrictions exposure;

    public PersonalOffers(NeighbourClients neighbours, PartnerExposureRestrictions exposure) {
        this.neighbours = neighbours;
        this.exposure = exposure;
    }

    public record Plan(Map<UUID, NotificationService.Personal> messages, Set<UUID> pushTo) {}

    enum Why { FAVORITE, NEAR, BEST }

    record Pick(LiveOffer offer, Why why, Double distanceM) {}

    public Plan plan(Collection<UUID> recipients, String titleTpl, String bodyTpl) {
        List<LiveOffer> offers = neighbours.liveOffers().stream()
                .filter(o -> !exposure.isRestricted(UUID.fromString(o.getPartnerId())))
                .toList();
        if (offers.isEmpty()) return new Plan(Map.of(), Set.of());

        Map<UUID, Set<String>> favorites = new HashMap<>();
        offers.stream().map(LiveOffer::getPartnerId).distinct().forEach(pid ->
                neighbours.partnerFavoriters(pid).forEach(u -> favorites.computeIfAbsent(u, k -> new HashSet<>()).add(pid)));
        var contacts = neighbours.contacts(recipients);
        LiveOffer best = offers.stream().max(Comparator.comparingDouble(PersonalOffers::discount)).orElseThrow();
        LocalTime now = LocalTime.now(KZ);

        Map<UUID, NotificationService.Personal> messages = new LinkedHashMap<>();
        Set<UUID> pushTo = new HashSet<>();
        for (UUID u : recipients) {
            Optional<UserPreferencesResponse> prefs = neighbours.preferences(u);
            Pick pick = choose(offers, best, favorites.getOrDefault(u, Set.of()), prefs.orElse(null));
            var c = contacts.get(u.toString());
            String name = c == null ? "" : firstName(c.getFirstName());
            messages.put(u, render(pick, name, titleTpl, bodyTpl));
            boolean allowed = MarketingPolicy.allowed(prefs, MarketingPolicy.Category.PROMO, now, false);
            if (allowed) pushTo.add(u);
        }
        return new Plan(messages, pushTo);
    }

    static Pick choose(List<LiveOffer> offers, LiveOffer best, Set<String> favoritePartners,
                       UserPreferencesResponse prefs) {
        boolean located = prefs != null && prefs.getHasLocation();
        Optional<LiveOffer> fav = offers.stream().filter(o -> favoritePartners.contains(o.getPartnerId()))
                .max(Comparator.comparingDouble(PersonalOffers::discount));
        if (fav.isPresent()) {
            LiveOffer o = fav.get();
            return new Pick(o, Why.FAVORITE, located ? distance(prefs, o) : null);
        }
        if (located) {
            Optional<LiveOffer> near = offers.stream()
                    .min(Comparator.comparingDouble(o -> distance(prefs, o)));
            if (near.isPresent() && distance(prefs, near.get()) <= NEAR_M) {
                return new Pick(near.get(), Why.NEAR, distance(prefs, near.get()));
            }
            return new Pick(best, Why.BEST, distance(prefs, best));
        }
        return new Pick(best, Why.BEST, null);
    }

    static NotificationService.Personal render(Pick p, String name, String titleTpl, String bodyTpl) {
        LiveOffer o = p.offer();
        Map<String, String> v = new HashMap<>();
        v.put("name", name);
        v.put("box", o.getTitle().trim());
        v.put("venue", o.getPartnerName().trim());
        v.put("price", money(o.getPriceCents()));
        int disc = (int) Math.round(discount(o));
        v.put("discount", disc > 0 ? disc + "%" : "");
        v.put("distance", p.distanceM() == null ? "" : km(p.distanceM()));
        v.put("until", HHMM.format(Instant.ofEpochSecond(o.getPickupWindowEnd().getSeconds()).atZone(KZ)));

        String title;
        String body;
        if (titleTpl == null || titleTpl.isBlank()) {
            title = (name.isEmpty() ? "" : name + ", ") + v.get("box") + " за " + v.get("price") + " ₸";
            StringBuilder sb = new StringBuilder();
            sb.append(switch (p.why()) {
                case FAVORITE -> "Снова в вашем избранном: " + v.get("venue");
                case NEAR -> v.get("venue") + (v.get("distance").isEmpty() ? "" : ", " + v.get("distance") + " от вас");
                case BEST -> "Лучшее предложение сейчас: " + v.get("venue");
            });
            if (!v.get("discount").isEmpty()) sb.append(" · скидка ").append(v.get("discount"));
            sb.append(" · забрать до ").append(v.get("until"));
            body = sb.toString();
        } else {
            title = fill(titleTpl, v);
            body = fill(bodyTpl == null ? "" : bodyTpl, v);
        }
        return new NotificationService.Personal(title, body, "foodsave://box/" + o.getBoxId());
    }

    /** Подстановка с чисткой: пустое значение не оставляет «, ,» и двойных пробелов. */
    static String fill(String tpl, Map<String, String> v) {
        String s = tpl;
        for (var e : v.entrySet()) s = s.replace("{" + e.getKey() + "}", e.getValue());
        return s.replaceAll("^[,\\s]+", "").replaceAll("\\s+,", ",").replaceAll(" {2,}", " ").trim();
    }

    static String firstName(String raw) {
        if (raw == null) return "";
        String n = raw.trim().split("\\s+")[0];
        if (n.length() < 2 || !n.chars().allMatch(Character::isLetter)) return "";
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    static double discount(LiveOffer o) {
        long orig = o.getOriginalPriceCents(), price = o.getPriceCents();
        return orig > price && orig > 0 ? (1.0 - (double) price / orig) * 100.0 : 0.0;
    }

    static String money(long cents) {
        long tenge = Math.round(cents / 100.0);
        String s = Long.toString(tenge);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) out.append(' ');
            out.append(s.charAt(i));
        }
        return out.toString();
    }

    static String km(double m) {
        if (m < 1000) return Math.max(50, Math.round(m / 50.0) * 50) + " м";
        return String.format(java.util.Locale.ROOT, "%.1f км", m / 1000.0).replace('.', ',');
    }

    static double distance(UserPreferencesResponse p, LiveOffer o) {
        double r = 6_371_000;
        double dLat = Math.toRadians(o.getLatitude() - p.getLatitude());
        double dLng = Math.toRadians(o.getLongitude() - p.getLongitude());
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(p.getLatitude())) * Math.cos(Math.toRadians(o.getLatitude()))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }
}
