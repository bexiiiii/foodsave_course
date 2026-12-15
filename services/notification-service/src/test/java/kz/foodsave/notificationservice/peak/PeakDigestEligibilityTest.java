package kz.foodsave.notificationservice.peak;

import com.google.protobuf.Timestamp;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Кому можно слать подборку и когда наступает окно. */
class PeakDigestEligibilityTest {

    private static final LocalTime LUNCH = LocalTime.of(11, 30);

    private static UserPreferencesResponse prefs(boolean push, boolean geo, boolean marketing, String qs, String qe) {
        return UserPreferencesResponse.newBuilder().setPush(push).setGeoPush(geo).setMarketing(marketing)
                .setQuietHoursStart(qs).setQuietHoursEnd(qe).build();
    }

    @Test
    void geoPartNeedsPushAndGeoPush() {
        assertTrue(PeakDigestService.geoAllowed(prefs(true, true, false, "", ""), LUNCH));
        assertFalse(PeakDigestService.geoAllowed(prefs(true, false, true, "", ""), LUNCH));
        assertFalse(PeakDigestService.geoAllowed(prefs(false, true, true, "", ""), LUNCH));
    }

    @Test
    void favoritePartNeedsOnlyPushNotMarketingConsent() {
        assertTrue(PeakDigestService.favoriteAllowed(prefs(true, false, true, "", ""), LUNCH));
        assertTrue(PeakDigestService.favoriteAllowed(prefs(true, true, false, "", ""), LUNCH));
        assertFalse(PeakDigestService.favoriteAllowed(prefs(false, true, true, "", ""), LUNCH));
    }

    @Test
    void personalQuietHoursBlockBothParts() {
        UserPreferencesResponse p = prefs(true, true, true, "11:00", "14:00");
        assertFalse(PeakDigestService.geoAllowed(p, LUNCH));
        assertFalse(PeakDigestService.favoriteAllowed(p, LUNCH));
        assertTrue(PeakDigestService.geoAllowed(p, LocalTime.of(18, 0)));
    }

    @Test
    void windowIsDueFromScheduledTimeForCatchUpMinutes() {
        Duration catchUp = Duration.ofMinutes(15);
        assertFalse(PeakDigestScheduler.due(LocalTime.of(11, 29), LUNCH, catchUp));
        assertTrue(PeakDigestScheduler.due(LocalTime.of(11, 30), LUNCH, catchUp));
        assertTrue(PeakDigestScheduler.due(LocalTime.of(11, 44), LUNCH, catchUp));
        assertFalse(PeakDigestScheduler.due(LocalTime.of(11, 45), LUNCH, catchUp));
        assertTrue(PeakDigestScheduler.due(LocalTime.of(0, 5), LocalTime.of(23, 55), catchUp), "across midnight");
    }

    @Test
    void liveOfferMapsWindowAndCategories() {
        LiveOffer o = LiveOffer.newBuilder().setBoxId("b1").setPartnerId("p1").setPartnerName("Pate").setTitle("Круассаны")
                .setPriceCents(99_000).setOriginalPriceCents(250_000)
                .setPickupWindowEnd(Timestamp.newBuilder().setSeconds(1_800_000_000L))
                .addFoodCategories("bakery").addFoodCategories("bakery").build();
        PeakDigestPlanner.Offer mapped = PeakDigestService.toOffer(o);
        assertNull(mapped.windowStart(), "old box-service without pickup_window_start");
        assertEquals(1_800_000_000L, mapped.windowEnd().getEpochSecond());
        assertEquals(Set.of("bakery"), mapped.categories());
    }

    @Test
    void campaignsAndTemplatesAreStable() {
        assertEquals("peak_lunch", PeakWindow.LUNCH.campaign());
        assertEquals("PEAK_DIGEST_EVENING", PeakWindow.EVENING.templateId());
        assertEquals(PeakWindow.LUNCH, PeakWindow.ofType("PEAK_DIGEST_LUNCH").orElseThrow());
        assertTrue(PeakWindow.ofType("NEW_BOX_NEARBY").isEmpty());
    }

    private static PeakDigestPlanner.Offer offer(String box, String partner, double lat, double lng) {
        return new PeakDigestPlanner.Offer(box, partner, "Venue", "Box", 100000, 200000, null,
                java.time.Instant.parse("2026-11-12T16:00:00Z"), lat, lng, java.util.Set.of());
    }

    @Test
    void peopleWithoutAZoneGetBoxesWithinThreeKilometresOfTheirLastLocation() {
        double lat = 51.128, lng = 71.430;
        var offers = java.util.List.of(
                offer("near-1", "p1", lat + 0.010, lng),      // ~1.1 км
                offer("near-2", "p1", lat + 0.004, lng),      // ~0.45 км, то же заведение
                offer("edge", "p2", lat + 0.026, lng),        // ~2.9 км
                offer("far", "p3", lat + 0.050, lng));        // ~5.6 км
        var nearby = PeakDigestService.nearbyPartners(lat, lng, offers, PeakDigestService.DEFAULT_RADIUS_M);
        assertEquals(java.util.Set.of("p1", "p2"), nearby.keySet());
        assertTrue(nearby.get("p1") < 600, "distance to the venue's closest box");
        assertTrue(PeakDigestService.nearbyPartners(lat + 1, lng, offers, PeakDigestService.DEFAULT_RADIUS_M).isEmpty());
    }
}
