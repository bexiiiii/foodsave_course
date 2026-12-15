package kz.foodsave.userservice.domain;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationPreferencesTest {

    private static NotificationPreferences fresh() {
        return new NotificationPreferences(UUID.randomUUID());
    }

    @Test
    void allMarketingTypesAreOnByDefault() {
        NotificationPreferences p = fresh();
        assertTrue(p.isFavoritesPushEnabled());
        assertTrue(p.isPromoPushEnabled());
        assertTrue(p.isGeoPushEnabled());
        assertTrue(p.legacyMarketing(), "the old single switch shows ON");
        assertEquals(Set.of("FAVORITES", "NEARBY", "PROMO"), p.activeMarketingTypes());
    }

    @Test
    void oldSingleSwitchTurnsFavoritesAndPromoOffAndOnTogether() {
        NotificationPreferences p = fresh();
        p.setLegacyMarketing(false);
        assertFalse(p.isFavoritesPushEnabled());
        assertFalse(p.isPromoPushEnabled());
        assertFalse(p.legacyMarketing());
        assertTrue(p.isGeoPushEnabled(), "«Рядом» has had its own switch all along");

        p.setLegacyMarketing(true);
        assertTrue(p.isFavoritesPushEnabled());
        assertTrue(p.isPromoPushEnabled());
    }

    @Test
    void oldSwitchStaysOnWhileAtLeastOneTypeIsOn() {
        NotificationPreferences p = fresh();
        p.setPromoPushEnabled(false);
        assertTrue(p.legacyMarketing());
        p.setFavoritesPushEnabled(false);
        assertFalse(p.legacyMarketing());
    }

    @Test
    void oldAppEchoingTheSwitchBackDoesNotUndoAPerTypeChoice() {
        NotificationPreferences p = fresh();
        p.setPromoPushEnabled(false);
        // Старое приложение сохраняет другую настройку и возвращает marketing = true, как получило.
        p.setLegacyMarketing(true);
        assertFalse(p.isPromoPushEnabled(), "promo stays off");
        assertTrue(p.isFavoritesPushEnabled());
    }

    @Test
    void switchingPushOffLeavesNoActiveMarketingType() {
        NotificationPreferences p = fresh();
        p.setPushEnabled(false);
        assertTrue(p.activeMarketingTypes().isEmpty());
    }
}
