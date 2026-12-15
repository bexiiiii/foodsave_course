package kz.foodsave.notificationservice.triggers;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * Поводы для маркетинговых пушей от analytics-service (notification.events,
 * customer.marketing.trigger): CART_ABANDONED, REVIEW_REQUEST, REORDER, HABIT_HOUR.
 */
@Configuration
public class MarketingTriggerListener {

    private static final Logger log = LoggerFactory.getLogger(MarketingTriggerListener.class);
    public static final String QUEUE = "notification.marketing.trigger";
    public static final String ROUTING = "customer.marketing.trigger";

    private final MarketingTriggers triggers;
    private final ObjectMapper mapper;

    public MarketingTriggerListener(MarketingTriggers triggers, ObjectMapper mapper) {
        this.triggers = triggers;
        this.mapper = mapper;
    }

    @Bean public TopicExchange notificationEventsForMarketingTriggers() {
        return new TopicExchange(RabbitExchanges.NOTIFICATION_EVENTS, true, false);
    }
    @Bean public Queue marketingTriggerQueue() { return DlqTopology.criticalQueue(QUEUE); }
    @Bean public Queue marketingTriggerDlq() { return DlqTopology.dlqFor(QUEUE); }

    @Bean
    public Binding marketingTriggerBinding(Queue marketingTriggerQueue,
                                           TopicExchange notificationEventsForMarketingTriggers) {
        return BindingBuilder.bind(marketingTriggerQueue).to(notificationEventsForMarketingTriggers).with(ROUTING);
    }

    @Bean
    public Binding marketingTriggerDlqBinding(Queue marketingTriggerDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(marketingTriggerDlq, dlxExchange, QUEUE);
    }

    @RabbitListener(queues = QUEUE)
    public void onTrigger(FoodSaveEvent<Object> envelope) {
        try {
            Map<String, Object> p = mapper.convertValue(envelope.payload(), new TypeReference<Map<String, Object>>() {});
            if (p == null) return;
            String type = p.get("type") == null ? null : p.get("type").toString();
            String outcome = triggers.handle(type, p);
            log.info("MARKETING_TRIGGER type={} customer={} box={} order={} result={}", type, p.get("customerId"),
                    p.get("boxId"), p.get("orderId"), outcome);
        } catch (Exception e) {
            // Маркетинговый повод не стоит повторных доставок: analytics-service пришлёт его снова.
            log.warn("marketing trigger handling failed: {}", e.getMessage());
        }
    }
}
