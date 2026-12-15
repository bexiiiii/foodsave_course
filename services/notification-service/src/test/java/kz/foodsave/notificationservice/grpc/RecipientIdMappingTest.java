package kz.foodsave.notificationservice.grpc;

import kz.foodsave.notificationservice.application.MarketingPolicy.Category;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Избранное и Day-0 знают внутренний users.id; устройства записаны на Keycloak-id. */
class RecipientIdMappingTest {

    private static final UUID INTERNAL = UUID.fromString("11111111-0000-0000-0000-000000000001");
    private static final UUID KEYCLOAK = UUID.fromString("22222222-0000-0000-0000-000000000002");
    private static final LocalTime NOON = LocalTime.of(12, 0);

    private static UserPreferencesResponse.Builder prefs() {
        return UserPreferencesResponse.newBuilder().setUserId(INTERNAL.toString())
                .setKeycloakId(KEYCLOAK.toString()).setPush(true).setGeoPush(true);
    }

    @Test
    void internalIdIsMappedToKeycloakId() {
        NeighbourClients.Recipient r = NeighbourClients.recipientOf(INTERNAL, Optional.of(prefs().build()));
        assertEquals(KEYCLOAK, r.userId());
        assertTrue(r.allows(Category.PROMO, NOON));
    }

    @Test
    void keycloakIdStaysAsIs() {
        assertEquals(KEYCLOAK, NeighbourClients.recipientOf(KEYCLOAK, Optional.of(prefs().build())).userId());
    }

    @Test
    void noSeparateAdConsentButPushSwitchAndQuietHoursCount() {
        assertTrue(NeighbourClients.recipientOf(INTERNAL, Optional.of(prefs().setMarketing(false).build()))
                .allows(Category.FAVORITES, NOON));
        assertFalse(NeighbourClients.recipientOf(INTERNAL, Optional.of(prefs().setPush(false).build()))
                .allows(Category.FAVORITES, NOON));
        assertFalse(NeighbourClients.recipientOf(INTERNAL,
                Optional.of(prefs().setQuietHoursStart("11:00").setQuietHoursEnd("13:00").build()))
                .allows(Category.PROMO, NOON));
    }

    @Test
    void unknownPreferencesKeepTheIdAndSendNothing() {
        NeighbourClients.Recipient r = NeighbourClients.recipientOf(INTERNAL, Optional.empty());
        assertEquals(INTERNAL, r.userId());
        assertFalse(r.allows(Category.PROMO, NOON));
    }
}
