package kz.foodsave.notificationservice.application;

import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Сообщает analytics-service о дошедшем до FCM пуше покупателю (notification.events,
 * push.sent). Там отправки лежат рядом с событиями приложения и заказами — отчёт
 * «отправлено → открыто → заказ за 24 часа» считается одним запросом.
 * Сбой публикации пуш не отменяет: журнал доставки остаётся в delivery_log.
 */
@Component
public class PushSentPublisher {

    private static final Logger log = LoggerFactory.getLogger(PushSentPublisher.class);
    public static final String ROUTING = "push.sent";

    private final EventPublisher events;

    public PushSentPublisher(EventPublisher events) {
        this.events = events;
    }

    /**
     * Контрольная группа: пуш прошёл все проверки, но намеренно не отправлен.
     * В аналитике это строка с held = true — по ней считаются заказы «без пуша».
     */
    public void withheld(UUID userId, String templateId, String campaignId) {
        send(UUID.randomUUID(), userId, templateId, campaignId, null, null, 0, true);
    }

    public void published(UUID notificationId, UUID userId, String templateId, String campaignId,
                          UUID broadcastId, String title, int devices) {
        send(notificationId, userId, templateId, campaignId, broadcastId, title, devices, false);
    }

    private void send(UUID notificationId, UUID userId, String templateId, String campaignId,
                      UUID broadcastId, String title, int devices, boolean held) {
        if (notificationId == null || userId == null) return;
        try {
            Map<String, Object> p = new HashMap<>();
            p.put("notificationId", notificationId.toString());
            p.put("userId", userId.toString());
            p.put("templateId", templateId);
            p.put("campaignId", campaignId);
            p.put("broadcastId", broadcastId == null ? null : broadcastId.toString());
            p.put("title", title);
            p.put("devices", devices);
            p.put("held", held);
            p.put("sentAt", Instant.now().toString());
            events.publish(RabbitExchanges.NOTIFICATION_EVENTS, ROUTING, p, "PUSH_SENT");
        } catch (Exception e) {
            log.warn("push.sent publish failed (notification={}): {}", notificationId, e.getMessage());
        }
    }
}
