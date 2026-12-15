package kz.foodsave.shared.realtime;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/** Отправка в STOMP-топики. Доступен при foodsave.realtime.enabled=true. */
@Component
@ConditionalOnProperty(prefix = "foodsave.realtime", name = "enabled", havingValue = "true")
public class RealtimePublisher {

    private final SimpMessagingTemplate messaging;

    public RealtimePublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public void toPartnerOrders(String partnerId, Object payload) {
        messaging.convertAndSend("/topic/partner/" + partnerId + "/orders", payload);
    }

    public void toAdminLiveOps(Object payload) {
        messaging.convertAndSend("/topic/admin/live-ops", payload);
    }

    public void toTopic(String topic, Object payload) {
        messaging.convertAndSend(topic, payload);
    }
}
