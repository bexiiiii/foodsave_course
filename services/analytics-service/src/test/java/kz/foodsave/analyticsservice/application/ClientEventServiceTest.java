package kz.foodsave.analyticsservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ClientEventServiceTest {
    @Test void normalizes_mobile_funnel_events_for_bi() {
        assertEquals("VIEW_BOX", ClientEventService.canonicalEventType("box_view"));
        assertEquals("CHECKOUT", ClientEventService.canonicalEventType("checkout_started"));
        assertEquals("PURCHASE", ClientEventService.canonicalEventType("purchase_success"));
    }

    @Test void drops_direct_identifiers_from_client_event_properties() {
        var safe = ClientEventService.sanitizeProperties(Map.of(
                "screen", "home",
                "email", "customer@foodsave.kz",
                "telegram_id", "123456",
                "price_kzt", 1490));

        assertEquals("home", safe.get("screen"));
        assertEquals(1490, safe.get("price_kzt"));
        assertFalse(safe.containsKey("email"));
        assertFalse(safe.containsKey("telegram_id"));
    }
}
