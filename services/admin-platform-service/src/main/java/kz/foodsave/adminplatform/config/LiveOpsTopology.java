package kz.foodsave.adminplatform.config;

import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Очереди Live Operations: новые/отменённые заказы + сбои оплаты. */
@Configuration
public class LiveOpsTopology {

    public static final String Q_ORDER_CREATED = "liveops.order.created";
    public static final String Q_ORDER_CANCELLED = "liveops.order.cancelled";
    public static final String Q_PAYMENT_FAILED = "liveops.payment.failed";

    @Bean
    public TopicExchange orderEventsForLiveOps() {
        return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false);
    }

    @Bean
    public TopicExchange paymentEventsForLiveOps() {
        return new TopicExchange(RabbitExchanges.PAYMENT_EVENTS, true, false);
    }

    private static Queue q(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", RabbitExchanges.DLX_FOODSAVE).build();
    }

    @Bean public Queue liveOpsOrderCreatedQueue() { return q(Q_ORDER_CREATED); }
    @Bean public Queue liveOpsOrderCancelledQueue() { return q(Q_ORDER_CANCELLED); }
    @Bean public Queue liveOpsPaymentFailedQueue() { return q(Q_PAYMENT_FAILED); }

    @Bean
    public Binding liveOpsOrderCreatedBinding(Queue liveOpsOrderCreatedQueue, TopicExchange orderEventsForLiveOps) {
        return BindingBuilder.bind(liveOpsOrderCreatedQueue).to(orderEventsForLiveOps)
                .with(RabbitExchanges.Routing.ORDER_CREATED);
    }

    @Bean
    public Binding liveOpsOrderCancelledBinding(Queue liveOpsOrderCancelledQueue, TopicExchange orderEventsForLiveOps) {
        return BindingBuilder.bind(liveOpsOrderCancelledQueue).to(orderEventsForLiveOps)
                .with(RabbitExchanges.Routing.ORDER_CANCELLED);
    }

    @Bean
    public Binding liveOpsPaymentFailedBinding(Queue liveOpsPaymentFailedQueue, TopicExchange paymentEventsForLiveOps) {
        return BindingBuilder.bind(liveOpsPaymentFailedQueue).to(paymentEventsForLiveOps)
                .with(RabbitExchanges.Routing.PAYMENT_FAILED);
    }
}
