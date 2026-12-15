package kz.foodsave.notificationservice.sender;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import kz.foodsave.notificationservice.application.NotificationCatalog;
import org.junit.jupiter.api.Test;

class PushSenderTest {

    /** Тексты ошибок из delivery_log прода: мёртвые токены отключаем, ошибку ключа APNs — нет. */
    @Test void permanent_errors_from_production_log() {
        assertTrue(PushSender.isPermanentMessage("FCM send failed: NotRegistered"));
        assertTrue(PushSender.isPermanentMessage("FCM send failed: InvalidRegistration"));
        assertTrue(PushSender.isPermanentMessage("FCM send failed: APNs device token is disabled"));
        assertTrue(PushSender.isPermanentMessage(
                "FCM send failed: The registration token is not a valid FCM registration token"));
        assertTrue(PushSender.isPermanentMessage("FCM send failed: UNREGISTERED Requested entity was not found."));
        assertFalse(PushSender.isPermanentMessage("FCM send failed: Invalid APNs credential."));
        assertFalse(PushSender.isPermanentMessage("FCM send failed: QUOTA_EXCEEDED"));
        assertFalse(PushSender.isPermanentMessage(null));
    }

    @Test void dry_run_multicast_keeps_order() {
        PushSender s = new PushSender(true, new org.springframework.beans.factory.support.StaticListableBeanFactory()
                .getBeanProvider(com.google.firebase.messaging.FirebaseMessaging.class));
        var out = s.sendMulticast(List.of("token-a-123456", "token-b-123456"), "t", "b", Map.of());
        assertEquals(2, out.size());
        assertEquals("token-a-123456", out.get(0).token());
        assertTrue(out.get(1).success());
    }

    /** В dry-run режиме сервиса проверять токены нечем — и ничего не гасим. */
    @Test void validation_needs_real_fcm() {
        PushSender s = new PushSender(true, new org.springframework.beans.factory.support.StaticListableBeanFactory()
                .getBeanProvider(com.google.firebase.messaging.FirebaseMessaging.class));
        assertFalse(s.canValidate());
        assertTrue(s.validateTokens(List.of("token-a-123456")).isEmpty());
    }

    @Test void catalog_maps_ab_variants_to_one_type() {
        assertEquals("NEW_BOX_NEARBY", NotificationCatalog.ofTemplate("NEW_BOX_LUNCH_B").orElseThrow().type());
        assertTrue(NotificationCatalog.ofTemplate("ADMIN_TEST").isEmpty());
    }

    @Test void orders_channel_only_for_marked_pushes() {
        assertTrue(PushSender.loud(Map.of(PushSender.CHANNEL_KEY, PushSender.ORDERS_CHANNEL)));
        assertFalse(PushSender.loud(Map.of("deepLink", "/notifications")));
        assertFalse(PushSender.loud(null));
    }

    @Test void admin_alerts_open_related_screen() {
        String id = "3f2b6c1e-8a7d-4b2e-9c11-0a1b2c3d4e5f";
        assertEquals("/admin/partner/" + id,
                kz.foodsave.notificationservice.application.AdminNotifier.routeOf("ADMIN_PARTNER_REGISTERED", id));
        assertEquals("/admin/ticket/" + id,
                kz.foodsave.notificationservice.application.AdminNotifier.routeOf("ADMIN_DISPUTE_OPENED", id));
        assertEquals("/admin/tickets",
                kz.foodsave.notificationservice.application.AdminNotifier.routeOf("ADMIN_TICKET_CREATED", null));
        assertEquals("/admin/refunds",
                kz.foodsave.notificationservice.application.AdminNotifier.routeOf("ADMIN_REFUND_REQUESTED", id));
        assertEquals("/admin/finance",
                kz.foodsave.notificationservice.application.AdminNotifier.routeOf("ADMIN_PAYOUT_REQUESTED", id));
        assertEquals("/admin/ops",
                kz.foodsave.notificationservice.application.AdminNotifier.routeOf("ADMIN_FRAUD_SIGNAL", null));
    }
}
