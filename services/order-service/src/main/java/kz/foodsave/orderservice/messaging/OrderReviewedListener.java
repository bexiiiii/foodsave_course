package kz.foodsave.orderservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.orderservice.application.OrderService;
import kz.foodsave.orderservice.config.RabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

@Component
public class OrderReviewedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderReviewedListener.class);

    private final OrderService orders;
    private final ObjectMapper mapper;

    public OrderReviewedListener(OrderService orders, ObjectMapper mapper) {
        this.orders = orders;
        this.mapper = mapper;
    }

    @RabbitListener(queues = RabbitTopology.Q_ORDER_REVIEWED)
    public void onOrderReviewed(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> payload = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            Object orderIdObj = payload.get("orderId");
            if (orderIdObj != null) {
                UUID orderId = UUID.fromString(orderIdObj.toString());
                orders.markReviewed(orderId);
                log.info("Order {} marked as reviewed via event", orderId);
            }
        } catch (Exception e) {
            log.warn("Failed to process order.reviewed event: {}", e.getMessage());
        }
    }
}
