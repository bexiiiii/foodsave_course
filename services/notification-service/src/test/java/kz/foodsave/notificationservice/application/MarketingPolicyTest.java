package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.application.MarketingPolicy.Category;
import kz.foodsave.notificationservice.application.MarketingPolicy.Priority;
import kz.foodsave.proto.user.UserPreferencesResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketingPolicyTest {

    private static final LocalTime NOON = LocalTime.of(12, 0);

    private static UserPreferencesResponse.Builder prefs() {
        return UserPreferencesResponse.newBuilder().setPush(true).setGeoPush(true)
                .setTypeSettings(true).setFavoritesPush(true).setPromoPush(true);
    }

    @Test
    void transactionalPushesAreNotMarketing() {
        for (String t : new String[]{"ORDER_CREATED", "ORDER_READY", "ORDER_COMPLETED", "ORDER_CANCELLED",
                "PICKUP_REMINDER_2H", "PICKUP_REMINDER_45M", "SUPPORT_MESSAGE"}) {
            assertFalse(MarketingPolicy.isMarketing(t), t);
        }
        for (String t : new String[]{"CART_REMINDER", "REVIEW_REQUEST", "REORDER_SUGGESTION", "DAY14_NO_REPEAT",
                "PEAK_DIGEST_HABIT", "FAVORITE_PARTNER_RESTOCKED"}) {
            assertTrue(MarketingPolicy.isMarketing(t), t);
        }
    }

    @Test
    void prioritiesOrderTriggersAboveDigestAboveReactivation() {
        assertTrue(MarketingPolicy.priority("CART_REMINDER").higherThan(MarketingPolicy.priority("DAY0_NO_PURCHASE")));
        assertTrue(MarketingPolicy.priority("DAY0_NO_PURCHASE").higherThan(MarketingPolicy.priority("PEAK_DIGEST_EVENING")));
        assertTrue(MarketingPolicy.priority("PEAK_DIGEST_LUNCH").higherThan(MarketingPolicy.priority("DAY7_NO_REPEAT")));
        assertEquals(Priority.TRIGGER, MarketingPolicy.priority("FAVORITE_PARTNER_RESTOCKED"));
        assertFalse(Priority.DIGEST.higherThan(Priority.DIGEST));
    }

    @Test
    void eachTypeHasItsOwnSwitch() {
        UserPreferencesResponse noFavorites = prefs().setFavoritesPush(false).build();
        assertFalse(MarketingPolicy.allowed(noFavorites, Category.FAVORITES, NOON));
        assertTrue(MarketingPolicy.allowed(noFavorites, Category.PROMO, NOON));
        assertTrue(MarketingPolicy.allowed(noFavorites, Category.NEARBY, NOON));

        UserPreferencesResponse noPromo = prefs().setPromoPush(false).build();
        assertFalse(MarketingPolicy.allowed(noPromo, Category.PROMO, NOON));
        assertTrue(MarketingPolicy.allowed(noPromo, Category.FAVORITES, NOON));

        UserPreferencesResponse noNearby = prefs().setGeoPush(false).build();
        assertFalse(MarketingPolicy.allowed(noNearby, Category.NEARBY, NOON));
        assertTrue(MarketingPolicy.allowed(noNearby, Category.PROMO, NOON));
    }

    @Test
    void pushOffAndPersonalQuietHoursSwitchEverythingOff() {
        for (Category c : Category.values()) {
            assertFalse(MarketingPolicy.allowed(prefs().setPush(false).build(), c, NOON), c.name());
            assertFalse(MarketingPolicy.allowed(
                    prefs().setQuietHoursStart("11:00").setQuietHoursEnd("13:00").build(), c, NOON), c.name());
        }
    }

    @Test
    void oldUserServiceWithoutTypeSettingsMeansTypesAreOn() {
        UserPreferencesResponse old = UserPreferencesResponse.newBuilder().setPush(true).setGeoPush(true).build();
        assertTrue(MarketingPolicy.allowed(old, Category.FAVORITES, NOON));
        assertTrue(MarketingPolicy.allowed(old, Category.PROMO, NOON));
    }

    @Test
    void unknownPreferencesFollowTheCallersDefault() {
        assertTrue(MarketingPolicy.allowed(Optional.empty(), Category.PROMO, NOON, true));
        assertFalse(MarketingPolicy.allowed(Optional.empty(), Category.PROMO, NOON, false));
    }
}
