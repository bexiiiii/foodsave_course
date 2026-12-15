package kz.foodsave.shared.messaging;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

@Component
public class EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);

    private final RabbitTemplate rabbitTemplate;

    public EventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public void publish(String exchange, String routingKey, Object payload, String eventType) {
        FoodSaveEvent<Object> event = FoodSaveEvent.of(eventType, payload);
        log.debug("Publishing event {} -> {}/{}", eventType, exchange, routingKey);
        rabbitTemplate.convertAndSend(exchange, routingKey, event);
    }
}
