package kz.foodsave.supportservice.messaging;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.supportservice.config.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Слушает терминальные события заказа. Используется как сигнал eligibility:
 * refund/dispute по заказу имеет смысл только после COMPLETED/CANCELLED.
 * В v1 — только логируем (валидация eligibility на стороне UI/JWT-owner);
 * задел для последующего хранения снапшота заказа и авто-закрытия споров.
 */
@Component
public class OrderEventsListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventsListener.class);

    @RabbitListener(queues = RabbitTopology.Q_ORDER_COMPLETED)
    public void onOrderCompleted(FoodSaveEvent<Object> envelope) {
        log.debug("support: order.completed received eventId={}", envelope.eventId());
    }

    @RabbitListener(queues = RabbitTopology.Q_ORDER_CANCELLED)
    public void onOrderCancelled(FoodSaveEvent<Object> envelope) {
        log.debug("support: order.cancelled received eventId={}", envelope.eventId());
    }
}
