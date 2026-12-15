package kz.foodsave.notificationservice.application;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PushAttributionTest {

    @Test
    void broadcastWins() {
        UUID id = UUID.fromString("cccccccc-0000-0000-0000-000000000003");
        assertEquals("broadcast_" + id, PushAttribution.campaignId("BROADCAST", "foodsave://home?campaign=x", id));
    }

    @Test
    void campaignFromDeepLinkThenTemplateName() {
        assertEquals("peak_lunch", PushAttribution.campaignId("PEAK_DIGEST_LUNCH", "foodsave://box/1?campaign=peak_lunch", null));
        assertEquals("peak_lunch", PushAttribution.campaignId("PEAK_DIGEST_LUNCH", "foodsave://box/1?a=b&campaign=peak_lunch", null));
        assertEquals("order_ready", PushAttribution.campaignId("ORDER_READY", "foodsave://orders/1", null));
        assertNull(PushAttribution.campaignId(null, null, null));
    }
}
