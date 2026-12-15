package kz.foodsave.notificationservice.application;

import com.google.protobuf.Timestamp;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PersonalOffersTest {

    private static final long END = ZonedDateTime.of(2026, 10, 23, 23, 0, 0, 0, ZoneId.of("Asia/Almaty")).toEpochSecond();

    private static LiveOffer offer(String id, String partner, String title, String venue, long price, long orig,
                                   double lat, double lng) {
        return LiveOffer.newBuilder().setBoxId(id).setPartnerId(partner).setTitle(title).setPartnerName(venue)
                .setPriceCents(price * 100).setOriginalPriceCents(orig * 100).setLatitude(lat).setLongitude(lng)
                .setPickupWindowEnd(Timestamp.newBuilder().setSeconds(END)).setQuantityAvailable(1).build();
    }

    private final LiveOffer near = offer("b1", "p1", "Панини с индейкой", "Coffi", 356, 890, 51.1280, 71.4300);
    private final LiveOffer far = offer("b2", "p2", "Торт", "Tortikipirogi", 1260, 4200, 51.2000, 71.5000);
    private final UserPreferencesResponse here = UserPreferencesResponse.newBuilder()
            .setHasLocation(true).setLatitude(51.1285).setLongitude(71.4310).build();

    @Test
    void nearestWinsWithinRadius() {
        var pick = PersonalOffers.choose(List.of(near, far), far, Set.of(), here);
        var m = PersonalOffers.render(pick, "Айгерим", null, null);
        assertEquals("Айгерим, Панини с индейкой за 356 ₸", m.title());
        assertEquals("Coffi, 100 м от вас · скидка 60% · забрать до 23:00", m.body());
        assertEquals("foodsave://box/b1", m.deepLink());
    }

    @Test
    void favoriteBeatsNearest() {
        var pick = PersonalOffers.choose(List.of(near, far), far, Set.of("p2"), here);
        assertEquals("Снова в вашем избранном: Tortikipirogi · скидка 70% · забрать до 23:00",
                PersonalOffers.render(pick, "", null, null).body());
    }

    @Test
    void customTemplateAndNoName() {
        var pick = PersonalOffers.choose(List.of(near, far), far, Set.of(), null);
        var m = PersonalOffers.render(pick, "", "{name}, ланч рядом!", "{box} в {venue} за {price} ₸ до {until}");
        assertEquals("ланч рядом!", m.title());
        assertEquals("Торт в Tortikipirogi за 1 260 ₸ до 23:00", m.body());
        assertEquals("", PersonalOffers.firstName("Me1"));
        assertEquals("Айдос", PersonalOffers.firstName("айдос Серикулы"));
    }
}
