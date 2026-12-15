package kz.foodsave.loyaltyservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.loyaltyservice.application.LoyaltyService;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.order.OrderStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class OrderCompletedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderCompletedListener.class);

    /** TODO: реальный вес еды резолвится из Box → MenuItem; в Phase 3.1 — конст. */
    private static final long DEFAULT_WEIGHT_GRAMS = 1000;

    private final LoyaltyService loyalty;
    private final ObjectMapper mapper;

    public OrderCompletedListener(LoyaltyService loyalty, ObjectMapper mapper) {
        this.loyalty = loyalty;
        this.mapper = mapper;
    }

    @RabbitListener(queues = "loyalty.order.completed")
    public void onOrderCompleted(FoodSaveEvent<Object> envelope) {
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<OrderStatusChangedEvent>() {});
            if (!"COMPLETED".equals(ev.newStatus())) return;
            UUID userId = UUID.fromString(ev.customerId());
            UUID orderId = UUID.fromString(ev.orderId());
            loyalty.awardForOrderCompleted(userId, orderId, DEFAULT_WEIGHT_GRAMS);
        } catch (Exception e) {
            log.warn("loyalty award failed: {}", e.getMessage());
            throw e; // → retry / DLQ
        }
    }
}
