package kz.foodsave.boxservice.messaging;

import kz.foodsave.boxservice.config.BoxRabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class PartnerAvailabilityEventListener {

    @RabbitListener(queues = BoxRabbitTopology.Q_PARTNER_AVAILABILITY)
    public void onPartnerAvailabilityChanged(FoodSaveEvent<Object> envelope) {
        // A venue's temporary or overnight availability must not change a box's
        // inventory. In particular, it must not hide boxes scheduled for tomorrow.
        // Operators control a specific box's visibility through the box endpoints.
    }
}
