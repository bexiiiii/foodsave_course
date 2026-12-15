package kz.foodsave.loyaltyservice.config;

import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitTopology {

    private static final String LOYALTY_QUEUE = "loyalty.order.completed";
    public static final String FINDS_PUBLISHED_QUEUE = "loyalty.foodsave.find.published";
    public static final String REFUND_BONUS_QUEUE = "loyalty.refund.approved";

    @Bean
    public TopicExchange orderEvents() {
        return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false);
    }

    @Bean
    public TopicExchange supportEventsForLoyalty() {
        return new TopicExchange(RabbitExchanges.SUPPORT_EVENTS, true, false);
    }

    @Bean
    public Queue loyaltyRefundApprovedQueue() {
        return DlqTopology.criticalQueue(REFUND_BONUS_QUEUE);
    }

    @Bean
    public Queue loyaltyRefundApprovedDlq() {
        return DlqTopology.dlqFor(REFUND_BONUS_QUEUE);
    }

    @Bean
    public Binding loyaltyRefundApprovedBinding(Queue loyaltyRefundApprovedQueue,
                                                TopicExchange supportEventsForLoyalty) {
        return BindingBuilder.bind(loyaltyRefundApprovedQueue).to(supportEventsForLoyalty)
                .with(RabbitExchanges.Routing.REFUND_APPROVED);
    }

    @Bean
    public Binding loyaltyRefundApprovedDlqBinding(Queue loyaltyRefundApprovedDlq,
                                                   TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(loyaltyRefundApprovedDlq, dlxExchange, REFUND_BONUS_QUEUE);
    }

    @Bean
    public Queue loyaltyOrderCompletedQueue() {
        return DlqTopology.criticalQueue(LOYALTY_QUEUE);
    }

    @Bean
    public Queue foodsaveFindPublishedQueue() {
        return DlqTopology.criticalQueue(FINDS_PUBLISHED_QUEUE);
    }

    @Bean
    public Queue foodsaveFindPublishedDlq() {
        return DlqTopology.dlqFor(FINDS_PUBLISHED_QUEUE);
    }

    @Bean
    public Binding foodsaveFindPublishedBinding(Queue foodsaveFindPublishedQueue,
                                                TopicExchange orderEvents) {
        return BindingBuilder.bind(foodsaveFindPublishedQueue).to(orderEvents)
                .with(RabbitExchanges.Routing.FOODSAVE_FIND_PUBLISHED);
    }

    @Bean
    public Binding foodsaveFindPublishedDlqBinding(Queue foodsaveFindPublishedDlq,
                                                   TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(foodsaveFindPublishedDlq, dlxExchange, FINDS_PUBLISHED_QUEUE);
    }

    @Bean
    public Queue loyaltyOrderCompletedDlq() {
        return DlqTopology.dlqFor(LOYALTY_QUEUE);
    }

    @Bean
    public Binding loyaltyOrderCompletedBinding(Queue loyaltyOrderCompletedQueue,
                                                TopicExchange orderEvents) {
        return BindingBuilder.bind(loyaltyOrderCompletedQueue).to(orderEvents)
                .with(RabbitExchanges.Routing.ORDER_COMPLETED);
    }

    @Bean
    public Binding loyaltyOrderCompletedDlqBinding(Queue loyaltyOrderCompletedDlq,
                                                   TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(loyaltyOrderCompletedDlq, dlxExchange, LOYALTY_QUEUE);
    }
}
