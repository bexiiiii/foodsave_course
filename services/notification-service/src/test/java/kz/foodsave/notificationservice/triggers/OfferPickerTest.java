package kz.foodsave.notificationservice.triggers;

import com.google.protobuf.Timestamp;
import kz.foodsave.proto.box.LiveOffer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfferPickerTest {

    /** 12 ноября 2026, 17:00 по Алматы. */
    static final Instant NOW = Instant.parse("2026-11-12T12:00:00Z");
    static final double LAT = 51.128, LNG = 71.430;

    static LiveOffer offer(String box, String partner, long price, long original, int left, int minutesToEnd,
                           double lat, double lng) {
        return LiveOffer.newBuilder().setBoxId(box).setPartnerId(partner).setPartnerName("Venue " + partner)
                .setTitle("Box " + box).setPriceCents(price).setOriginalPriceCents(original)
                .setQuantityAvailable(left).setLatitude(lat).setLongitude(lng)
                .setPickupWindowEnd(Timestamp.newBuilder().setSeconds(NOW.getEpochSecond() + minutesToEnd * 60L))
                .build();
    }

    @Test
    void soldOutOrEndingSoonIsNotOffered() {
        assertFalse(OfferPicker.available(offer("a", "p", 100000, 200000, 0, 180, LAT, LNG), NOW), "sold out");
        assertFalse(OfferPicker.available(offer("a", "p", 100000, 200000, 3, 30, LAT, LNG), NOW), "window ends in 30 min");
        assertFalse(OfferPicker.available(offer("a", "p", 100000, 200000, 3, -10, LAT, LNG), NOW), "window passed");
        assertTrue(OfferPicker.available(offer("a", "p", 100000, 200000, 3, 180, LAT, LNG), NOW));
    }

    @Test
    void sameBoxOnlyWhileItIsOnSale() {
        List<LiveOffer> offers = List.of(offer("a", "p1", 100000, 200000, 0, 180, LAT, LNG),
                offer("b", "p1", 100000, 200000, 2, 180, LAT, LNG));
        assertTrue(OfferPicker.byBox(offers, "a", NOW).isEmpty());
        assertEquals("b", OfferPicker.byBox(offers, "b", NOW).orElseThrow().getBoxId());
        assertTrue(OfferPicker.byBox(offers, "missing", NOW).isEmpty());
    }

    @Test
    void anotherBoxOfTheSameVenueWithTheBestDiscount() {
        List<LiveOffer> offers = List.of(offer("a", "p1", 150000, 200000, 2, 180, LAT, LNG),
                offer("b", "p1", 80000, 200000, 2, 180, LAT, LNG),
                offer("c", "p2", 10000, 200000, 2, 180, LAT, LNG));
        assertEquals("b", OfferPicker.byPartner(offers, "p1", NOW).orElseThrow().getBoxId());
        assertTrue(OfferPicker.byPartner(offers, "p9", NOW).isEmpty());
    }

    @Test
    void venueThePersonAlreadyBoughtFromBeatsACheaperStranger() {
        List<LiveOffer> offers = List.of(offer("known", "p1", 150000, 200000, 2, 180, LAT + 0.02, LNG),
                offer("cheap", "p2", 60000, 200000, 2, 180, LAT, LNG));
        assertEquals("known", OfferPicker.best(offers, LAT, LNG, Map.of("p1", 2), Set.of(), NOW).orElseThrow().getBoxId());
        assertEquals("cheap", OfferPicker.best(offers, LAT, LNG, Map.of(), Set.of(), NOW).orElseThrow().getBoxId());
    }

    @Test
    void farAwayAndRestrictedVenuesAreSkipped() {
        LiveOffer far = offer("far", "p1", 60000, 200000, 2, 180, LAT + 0.5, LNG);
        LiveOffer near = offer("near", "p2", 150000, 200000, 2, 180, LAT + 0.005, LNG);
        assertEquals("near", OfferPicker.best(List.of(far, near), LAT, LNG, Map.of(), Set.of(), NOW).orElseThrow().getBoxId());
        assertTrue(OfferPicker.best(List.of(far), LAT, LNG, Map.of(), Set.of(), NOW).isEmpty());
        assertTrue(OfferPicker.best(List.of(near), LAT, LNG, Map.of(), Set.of("p2"), NOW).isEmpty());
        assertEquals("far", OfferPicker.best(List.of(far), null, null, Map.of(), Set.of(), NOW).orElseThrow().getBoxId(),
                "location unknown — distance is not a filter");
    }

    @Test
    void textNamesVenueBoxPriceDeadlineAndStock() {
        Map<String, String> p = OfferPicker.params(offer("a", "p1", 126000, 300000, 3, 240, LAT, LNG), NOW, "ru");
        assertEquals("Venue p1", p.get("partnerName"));
        assertEquals("Box a", p.get("boxTitle"));
        assertEquals("1 260", p.get("price"));
        assertEquals("до 21:00", p.get("pickupUntil"));
        assertEquals("3", p.get("left"));
        assertEquals("until 21:00", OfferPicker.params(offer("a", "p1", 126000, 300000, 3, 240, LAT, LNG), NOW, "en").get("pickupUntil"));
    }
}
