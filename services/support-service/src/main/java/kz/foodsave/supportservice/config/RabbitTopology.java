package kz.foodsave.supportservice.config;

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

    public static final String Q_ORDER_COMPLETED = "support.order.completed";
    public static final String Q_ORDER_CANCELLED = "support.order.cancelled";

    @Bean
    public TopicExchange supportEventsExchange() {
        return new TopicExchange(RabbitExchanges.SUPPORT_EVENTS, true, false);
    }

    @Bean
    public TopicExchange orderEventsExchangeRef() {
        // Declared idempotently; order-service owns it but consumers must ensure it exists.
        return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false);
    }

    @Bean
    public Queue supportOrderCompletedQueue() {
        return QueueBuilder.durable(Q_ORDER_COMPLETED)
                .withArgument("x-dead-letter-exchange", RabbitExchanges.DLX_FOODSAVE)
                .build();
    }

    @Bean
    public Queue supportOrderCancelledQueue() {
        return QueueBuilder.durable(Q_ORDER_CANCELLED)
                .withArgument("x-dead-letter-exchange", RabbitExchanges.DLX_FOODSAVE)
                .build();
    }

    @Bean
    public Binding supportOrderCompletedBinding() {
        return BindingBuilder.bind(supportOrderCompletedQueue())
                .to(orderEventsExchangeRef()).with(RabbitExchanges.Routing.ORDER_COMPLETED);
    }

    @Bean
    public Binding supportOrderCancelledBinding() {
        return BindingBuilder.bind(supportOrderCancelledQueue())
                .to(orderEventsExchangeRef()).with(RabbitExchanges.Routing.ORDER_CANCELLED);
    }
}
