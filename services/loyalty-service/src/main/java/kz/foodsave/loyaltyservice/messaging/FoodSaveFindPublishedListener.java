package kz.foodsave.loyaltyservice.messaging;

import java.util.Map;
import java.util.UUID;
import kz.foodsave.loyaltyservice.application.LoyaltyService;
import kz.foodsave.loyaltyservice.config.RabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** Awards a verified creator badge only after a FoodSave Find is published. */
@Component
public class FoodSaveFindPublishedListener {
    private static final Logger log = LoggerFactory.getLogger(FoodSaveFindPublishedListener.class);
    private final LoyaltyService loyalty;

    public FoodSaveFindPublishedListener(LoyaltyService loyalty) {
        this.loyalty = loyalty;
    }

    @RabbitListener(queues = RabbitTopology.FINDS_PUBLISHED_QUEUE)
    public void onPublished(FoodSaveEvent<Object> envelope) {
        if (!(envelope.payload() instanceof Map<?, ?> payload)) return;
        Object rawCustomerId = payload.get("customerId");
        if (rawCustomerId == null) {
            log.warn("foodsave.find.published without customerId: {}", payload);
            return;
        }
        try {
            loyalty.awardAchievement(UUID.fromString(rawCustomerId.toString()), "FOODSAVE_CREATOR");
        } catch (RuntimeException e) {
            log.warn("FoodSave Find badge award failed: {}", e.getMessage());
            throw e;
        }
    }
}
