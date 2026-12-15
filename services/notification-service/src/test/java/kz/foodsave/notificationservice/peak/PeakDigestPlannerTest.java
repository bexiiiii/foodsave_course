package kz.foodsave.notificationservice.peak;

import kz.foodsave.notificationservice.peak.PeakDigestPlanner.Audience;
import kz.foodsave.notificationservice.peak.PeakDigestPlanner.Offer;
import kz.foodsave.notificationservice.peak.PeakDigestPlanner.Reason;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeakDigestPlannerTest {

    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final Instant NOW = ZonedDateTime.of(2026, 11, 5, 11, 30, 0, 0, KZ).toInstant();
    private static final Duration LEAD = Duration.ofMinutes(45);
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    private static Instant at(int h, int m) {
        return ZonedDateTime.of(2026, 11, 5, h, m, 0, 0, KZ).toInstant();
    }

    private static Offer offer(String box, String partner, String venue, long priceTenge, long origTenge,
                               Instant start, Instant end, Set<String> cats) {
        return new Offer(box, partner, venue, "Бокс " + box, priceTenge * 100, origTenge * 100, start, end,
                43.24, 76.90, cats);
    }

    private static Offer offer(String box, String partner, long priceTenge, long origTenge) {
        return offer(box, partner, "Venue " + partner, priceTenge, origTenge, at(10, 0), at(21, 0), Set.of());
    }

    /** Подписан на зону с p1/p2/p3, гео и реклама разрешены, ничего больше о нём не знаем. */
    private static Audience audience(Map<String, Double> zone, Set<String> favorites, Map<String, Integer> ordered,
                                     Set<String> cats) {
        return new Audience(USER, "ru", true, true, zone, favorites, ordered, cats, null, null, Set.of());
    }

    private static Audience plain(Map<String, Double> zone) {
        return audience(zone, Set.of(), Map.of(), Set.of());
    }

    // ───────────────────────────── отбор ─────────────────────────────

    @Test
    void boxEndingWithinLeadIsNotAvailable() {
        Offer soon = offer("b1", "p1", "V", 990, 2000, at(10, 0), at(12, 15), Set.of());
        Offer ok = offer("b2", "p1", "V", 990, 2000, at(10, 0), at(12, 16), Set.of());
        assertFalse(PeakDigestPlanner.available(soon, NOW, LEAD), "ends exactly at now+45m");
        assertTrue(PeakDigestPlanner.available(ok, NOW, LEAD));
    }

    @Test
    void onlyZoneAndFavoriteVenuesAreCandidates() {
        Audience a = audience(Map.of("p1", 300.0), Set.of("p2"), Map.of("p3", 4), Set.of());
        var list = PeakDigestPlanner.candidates(a,
                List.of(offer("b1", "p1", 990, 2000), offer("b2", "p2", 990, 2000), offer("b3", "p3", 990, 2000)),
                NOW, LEAD);
        // p3: заказывал раньше, но не в зоне и не в избранном — не пишем.
        assertEquals(List.of("b2", "b1"), list.stream().map(s -> s.offer().boxId()).toList());
    }

    @Test
    void geoDisallowedKeepsOnlyFavorites() {
        Audience a = new Audience(USER, "ru", false, true, Map.of("p1", 300.0), Set.of("p2"), Map.of(), Set.of(),
                null, null, Set.of());
        var list = PeakDigestPlanner.candidates(a, List.of(offer("b1", "p1", 990, 2000), offer("b2", "p2", 990, 2000)),
                NOW, LEAD);
        assertEquals(List.of("b2"), list.stream().map(s -> s.offer().boxId()).toList());
    }

    @Test
    void marketingDisallowedKeepsOnlyZoneEvenForFavoriteVenue() {
        // Избранное — рекламная подписка: без marketing заведение проходит, только если оно в зоне.
        Audience a = new Audience(USER, "ru", true, false, Map.of("p1", 300.0), Set.of("p2"), Map.of(), Set.of(),
                null, null, Set.of());
        var list = PeakDigestPlanner.candidates(a, List.of(offer("b1", "p1", 990, 2000), offer("b2", "p2", 990, 2000)),
                NOW, LEAD);
        assertEquals(List.of("b1"), list.stream().map(s -> s.offer().boxId()).toList());
    }

    @Test
    void eligibilityNeedsAnAllowedNonEmptySource() {
        assertFalse(PeakDigestPlanner.eligible(new Audience(USER, "ru", false, false, Map.of("p1", 1.0), Set.of("p2"),
                Map.of(), Set.of(), null, null, Set.of())));
        assertFalse(PeakDigestPlanner.eligible(new Audience(USER, "ru", true, true, Map.of(), Set.of(),
                Map.of("p1", 3), Set.of(), null, null, Set.of())), "past orders alone are not a subscription");
        assertFalse(PeakDigestPlanner.eligible(new Audience(USER, "ru", true, false, Map.of(), Set.of("p2"),
                Map.of(), Set.of(), null, null, Set.of())), "favorites without marketing consent");
        assertTrue(PeakDigestPlanner.eligible(new Audience(USER, "ru", false, true, Map.of(), Set.of("p2"),
                Map.of(), Set.of(), null, null, Set.of())));
    }

    @Test
    void venuePushedTodayIsSkipped() {
        Audience a = new Audience(USER, "ru", true, true, Map.of("p1", 300.0, "p2", 900.0), Set.of(), Map.of(),
                Set.of(), null, null, Set.of("p1"));
        var list = PeakDigestPlanner.candidates(a, List.of(offer("b1", "p1", 990, 2000), offer("b2", "p2", 990, 2000)),
                NOW, LEAD);
        assertEquals(List.of("b2"), list.stream().map(s -> s.offer().boxId()).toList());
    }

    // ───────────────────────────── очки ─────────────────────────────

    @Test
    void tiersAreStrictlyOrdered() {
        Map<String, Double> zone = Map.of("fav", 4_900.0, "ord", 4_900.0, "cat", 4_900.0, "near", 50.0, "cheap", 4_900.0);
        Audience a = audience(zone, Set.of("fav"), Map.of("ord", 1), Set.of("bakery"));
        Offer fav = offer("b-fav", "fav", "Fav", 3000, 3000, at(10, 0), at(21, 0), Set.of());
        Offer ord = offer("b-ord", "ord", "Ord", 3000, 3000, at(10, 0), at(21, 0), Set.of());
        // Совпала категория — выше, чем ближайший бокс с огромной скидкой.
        Offer cat = offer("b-cat", "cat", "Cat", 3000, 3000, at(10, 0), at(21, 0), Set.of("bakery"));
        Offer near = offer("b-near", "near", "Near", 100, 10_000, at(10, 0), at(21, 0), Set.of());
        Offer cheap = offer("b-cheap", "cheap", "Cheap", 500, 5000, at(10, 0), at(21, 0), Set.of());

        var list = PeakDigestPlanner.candidates(a, List.of(cheap, near, cat, ord, fav), NOW, LEAD);
        assertEquals(List.of("b-fav", "b-ord", "b-cat", "b-near", "b-cheap"),
                list.stream().map(s -> s.offer().boxId()).toList());
        assertEquals(Reason.FAVORITE, list.get(0).reason());
        assertEquals(Reason.ORDERED_BEFORE, list.get(1).reason());
        assertEquals(Reason.CATEGORY, list.get(2).reason());
        assertEquals(Reason.NEARBY, list.get(3).reason());
    }

    @Test
    void lowerTiersNeverOutweighHigherTier() {
        double maxBelowCategory = PeakDigestPlanner.DISTANCE_MAX + PeakDigestPlanner.DISCOUNT_MAX + PeakDigestPlanner.PRICE_MAX;
        assertTrue(maxBelowCategory < PeakDigestPlanner.CATEGORY);
        double maxBelowOrdered = PeakDigestPlanner.CATEGORY * PeakDigestPlanner.CATEGORY_MAX_MATCHES + maxBelowCategory;
        assertTrue(maxBelowOrdered < PeakDigestPlanner.ORDERED);
        double maxBelowFavorite = PeakDigestPlanner.ORDERED
                + PeakDigestPlanner.ORDERED_PER_ORDER * PeakDigestPlanner.ORDERED_MAX_COUNT + maxBelowOrdered;
        assertTrue(maxBelowFavorite < PeakDigestPlanner.FAVORITE);
    }

    @Test
    void moreOrdersAtVenueRankHigher() {
        Audience a = audience(Map.of("p1", 1000.0, "p2", 1000.0), Set.of(), Map.of("p1", 1, "p2", 4), Set.of());
        var list = PeakDigestPlanner.candidates(a, List.of(offer("b1", "p1", 990, 2000), offer("b2", "p2", 990, 2000)),
                NOW, LEAD);
        assertEquals("b2", list.get(0).offer().boxId());
    }

    @Test
    void closerWinsThenBiggerDiscount() {
        Audience a = plain(Map.of("p1", 2_000.0, "p2", 300.0));
        var list = PeakDigestPlanner.candidates(a, List.of(offer("b1", "p1", 500, 5000), offer("b2", "p2", 990, 1200)),
                NOW, LEAD);
        // 1,7 км ближе = +20 очков расстояния; разница в скидке (90 % против 17,5 %) — +22: здесь скидка решает.
        assertEquals("b1", list.get(0).offer().boxId());

        Audience same = plain(Map.of("p1", 500.0, "p2", 500.0));
        var tie = PeakDigestPlanner.candidates(same, List.of(offer("b1", "p1", 990, 1000), offer("b2", "p2", 990, 3000)),
                NOW, LEAD);
        assertEquals("b2", tie.get(0).offer().boxId(), "same distance — bigger discount");
    }

    @Test
    void distanceFallsBackToLastLocation() {
        Audience a = new Audience(USER, "ru", true, true, Map.of(), Set.of("p1"), Map.of(), Set.of(),
                43.24, 76.90, Set.of());
        Offer o = offer("b1", "p1", 990, 2000);
        assertEquals(0.0, PeakDigestPlanner.distanceM(a, o), 1.0);
        Audience unknown = new Audience(USER, "ru", true, true, Map.of(), Set.of("p1"), Map.of(), Set.of(),
                null, null, Set.of());
        assertEquals(null, PeakDigestPlanner.distanceM(unknown, o));
        assertEquals(0.0, PeakDigestPlanner.distancePoints(null));
        assertEquals(0.0, PeakDigestPlanner.distancePoints(9_000.0));
    }

    @Test
    void sameScoreEndingSoonerFirst() {
        Audience a = plain(Map.of("p1", 500.0));
        Offer late = offer("b1", "p1", "V", 990, 2000, at(10, 0), at(21, 0), Set.of());
        Offer early = offer("b2", "p1", "V", 990, 2000, at(10, 0), at(14, 0), Set.of());
        var list = PeakDigestPlanner.candidates(a, List.of(late, early), NOW, LEAD);
        assertEquals("b2", list.get(0).offer().boxId());
    }

    // ───────────────────────────── пуш ─────────────────────────────

    @Test
    void severalBoxesNameTheBestAndLinkToMap() {
        Audience a = audience(Map.of("p1", 300.0, "p2", 700.0, "p3", 900.0), Set.of("p1"), Map.of(), Set.of());
        Offer pate = offer("b1", "p1", "Pate", 990, 2500, at(10, 0), at(21, 0), Set.of());
        var d = PeakDigestPlanner.plan(a, List.of(pate, offer("b2", "p2", 990, 2000), offer("b3", "p3", 1500, 3000)),
                NOW, LEAD, PeakWindow.LUNCH).orElseThrow();
        assertEquals("b1", d.top().offer().boxId());
        assertEquals(2, d.others());
        assertEquals("Pate", d.params().get("partnerName"));
        assertEquals("990", d.params().get("price"));
        assertEquals("до 21:00", d.params().get("pickupUntil"));
        assertEquals(" · ещё 2 рядом", d.params().get("moreText"));
        assertEquals("foodsave://map?campaign=peak_lunch", d.deepLink());
    }

    @Test
    void singleBoxLinksToItWithCampaign() {
        Audience a = plain(Map.of("p1", 300.0));
        Offer later = offer("b9", "p1", "Pate", 1260, 2500, at(19, 0), at(21, 0), Set.of());
        var d = PeakDigestPlanner.plan(a, List.of(later), NOW, LEAD, PeakWindow.EVENING).orElseThrow();
        assertEquals("foodsave://box/b9?campaign=peak_evening", d.deepLink());
        assertEquals("", d.params().get("moreText"));
        assertEquals("с 19:00 до 21:00", d.params().get("pickupUntil"));
        assertEquals("1 260", d.params().get("price"));
        assertEquals("300 м", d.params().get("distance"));
    }

    @Test
    void nothingToOfferMeansNoPush() {
        Audience a = plain(Map.of("p1", 300.0));
        assertTrue(PeakDigestPlanner.plan(a, List.of(offer("b1", "p2", 990, 2000)), NOW, LEAD, PeakWindow.LUNCH).isEmpty());
        Offer closing = offer("b2", "p1", "V", 990, 2000, at(10, 0), at(12, 0), Set.of());
        assertTrue(PeakDigestPlanner.plan(a, List.of(closing), NOW, LEAD, PeakWindow.LUNCH).isEmpty());
    }

    @Test
    void textsFollowLocale() {
        assertEquals("kz", PeakDigestPlanner.normalizeLocale("kk"));
        assertEquals("en", PeakDigestPlanner.normalizeLocale("en-US"));
        assertEquals("ru", PeakDigestPlanner.normalizeLocale(null));
        assertEquals(" · 3 more nearby", PeakDigestPlanner.moreText(3, "en"));
        assertEquals("21:00 дейін", PeakDigestPlanner.pickupUntil(at(10, 0), at(21, 0), NOW, "kz"));
        assertEquals("from 19:00 to 21:00", PeakDigestPlanner.pickupUntil(at(19, 0), at(21, 0), NOW, "en"));
        assertEquals("до 21:00", PeakDigestPlanner.pickupUntil(null, at(21, 0), NOW, "ru"));
    }
}
