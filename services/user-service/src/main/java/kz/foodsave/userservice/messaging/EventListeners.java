package kz.foodsave.userservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.order.OrderCreatedEvent;
import kz.foodsave.shared.domain.event.order.OrderStatusChangedEvent;
import kz.foodsave.userservice.application.TrustScoreService;
import kz.foodsave.userservice.config.RabbitTopology;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Заказ создан/выдан/сорвался → Trust Score и hasOrdered (для Day-0) обновляются. */
@Component
public class EventListeners {

    private static final Logger log = LoggerFactory.getLogger(EventListeners.class);

    private final TrustScoreService trustScore;
    private final UserAccountRepository users;
    private final ObjectMapper mapper;

    public EventListeners(TrustScoreService trustScore, UserAccountRepository users, ObjectMapper mapper) {
        this.trustScore = trustScore;
        this.users = users;
        this.mapper = mapper;
    }

    @RabbitListener(queues = RabbitTopology.ORDER_COMPLETED_QUEUE)
    public void onOrderCompleted(FoodSaveEvent<Object> envelope) {
        handle(envelope);
    }

    @RabbitListener(queues = RabbitTopology.ORDER_CANCELLED_QUEUE)
    public void onOrderCancelled(FoodSaveEvent<Object> envelope) {
        handle(envelope);
    }

    private void handle(FoodSaveEvent<Object> envelope) {
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            trustScore.onOrderStatusChanged(
                    UUID.fromString(ev.customerId()), UUID.fromString(ev.orderId()), ev.newStatus());
        } catch (Exception e) {
            log.warn("trust score event handling failed: {}", e.getMessage());
        }
    }

    /** Первая успешная оплата — снимает человека с Day-0-триггера навсегда. */
    @RabbitListener(queues = RabbitTopology.ORDER_CREATED_QUEUE)
    @Transactional
    public void onOrderCreated(FoodSaveEvent<Object> envelope) {
        try {
            OrderCreatedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            users.findById(UUID.fromString(ev.customerId())).ifPresent(u -> {
                if (!u.isHasOrdered()) u.markHasOrdered();
            });
        } catch (Exception e) {
            log.warn("has-ordered flag update failed: {}", e.getMessage());
        }
    }
}
