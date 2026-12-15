package kz.foodsave.analyticsservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.analyticsservice.application.PushCampaignRepository;
import kz.foodsave.analyticsservice.config.RabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** push.sent от notification-service → analytics.push_deliveries; отписки от user-service → push_unsubscribes. */
@Component
public class PushSentListener {

    private static final Logger log = LoggerFactory.getLogger(PushSentListener.class);

    private final PushCampaignRepository pushes;
    private final ObjectMapper mapper;

    public PushSentListener(PushCampaignRepository pushes, ObjectMapper mapper) {
        this.pushes = pushes;
        this.mapper = mapper;
    }

    @RabbitListener(queues = RabbitTopology.PUSH_SENT_QUEUE)
    public void onPushSent(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = mapper.convertValue(envelope.payload(), new TypeReference<Map<String, Object>>() {});
            if (p == null) return;
            UUID notificationId = uuid(p.get("notificationId"));
            UUID userId = uuid(p.get("userId"));
            if (notificationId == null || userId == null) return;
            pushes.saveDelivery(notificationId, userId, str(p.get("templateId")), str(p.get("campaignId")),
                    uuid(p.get("broadcastId")), str(p.get("title")),
                    p.get("devices") instanceof Number n ? n.intValue() : 1, instant(p.get("sentAt")),
                    Boolean.TRUE.equals(p.get("held")));
        } catch (Exception e) {
            // Битое событие не должно крутиться в очереди: отчёт переживёт одну потерянную отправку.
            log.warn("push.sent handling failed: {}", e.getMessage());
        }
    }

    @RabbitListener(queues = RabbitTopology.PUSH_UNSUBSCRIBED_QUEUE)
    public void onUnsubscribed(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = mapper.convertValue(envelope.payload(), new TypeReference<Map<String, Object>>() {});
            if (p == null) return;
            UUID userId = uuid(p.get("userId"));
            if (userId == null) return;
            pushes.saveUnsubscribe(userId, str(p.get("types")), instant(p.get("at")));
        } catch (Exception e) {
            log.warn("push unsubscribe handling failed: {}", e.getMessage());
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static UUID uuid(Object o) {
        try {
            return o == null || o.toString().isBlank() ? null : UUID.fromString(o.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant instant(Object o) {
        try {
            return o == null ? Instant.now() : Instant.parse(o.toString());
        } catch (Exception e) {
            return Instant.now();
        }
    }
}
