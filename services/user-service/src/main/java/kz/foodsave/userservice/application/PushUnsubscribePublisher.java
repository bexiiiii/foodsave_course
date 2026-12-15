package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Покупатель выключил маркетинговые пуши (все или один тип) — сообщаем аналитике
 * (notification.events, customer.push.unsubscribed): отписка относится к последнему
 * пушу перед ней, так видно, какие шаблоны раздражают. Сбой брокера настройки не ломает.
 */
@Component
public class PushUnsubscribePublisher {

    private static final Logger log = LoggerFactory.getLogger(PushUnsubscribePublisher.class);
    public static final String ROUTING = "customer.push.unsubscribed";

    private final RabbitTemplate rabbit;

    public PushUnsubscribePublisher(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    /**
     * @param keycloakId  покупатель (на этот id записаны отправки пушей)
     * @param switchedOff что выключено: FAVORITES, NEARBY, PROMO
     */
    public void publish(String keycloakId, Collection<String> switchedOff) {
        try {
            Map<String, Object> p = new HashMap<>();
            p.put("userId", keycloakId);
            p.put("types", String.join(",", switchedOff));
            p.put("at", Instant.now().toString());
            rabbit.convertAndSend(RabbitExchanges.NOTIFICATION_EVENTS, ROUTING,
                    FoodSaveEvent.of("CUSTOMER_PUSH_UNSUBSCRIBED", p));
        } catch (Exception e) {
            log.warn("push unsubscribe for {} not sent: {}", keycloakId, e.getMessage());
        }
    }
}
