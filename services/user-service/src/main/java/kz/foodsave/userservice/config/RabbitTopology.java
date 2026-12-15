package kz.foodsave.userservice.config;

import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Trust Score считается по заказам, а живёт в user-service. Свои очереди —
 * не общие с notification-service: одна очередь с одним именем на несколько
 * сервисов делила бы сообщения между ними round-robin, а не дублировала.
 */
@Configuration
public class RabbitTopology {

    private static final int EVENT_TTL_MILLIS = 86_400_000;

    public static final String ORDER_COMPLETED_QUEUE = "user.order.completed";
    public static final String ORDER_CANCELLED_QUEUE = "user.order.cancelled";
    /** order.created — только чтобы пометить hasOrdered=true для Day-0-триггера. */
    public static final String ORDER_CREATED_QUEUE = "user.order.created";

    @Bean public TopicExchange orderEvents() { return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false); }
    /** Сюда публикуется customer.reactivation.trigger (Day-0) — notification-service слушает сам. */
    @Bean public TopicExchange notificationEvents() { return new TopicExchange(RabbitExchanges.NOTIFICATION_EVENTS, true, false); }

    @Bean public Queue userOrderCompletedQueue() { return eventQueue(ORDER_COMPLETED_QUEUE); }
    @Bean public Queue userOrderCancelledQueue() { return eventQueue(ORDER_CANCELLED_QUEUE); }
    @Bean public Queue userOrderCreatedQueue() { return eventQueue(ORDER_CREATED_QUEUE); }
    @Bean public Queue userOrderCompletedDlq() { return DlqTopology.dlqFor(ORDER_COMPLETED_QUEUE); }
    @Bean public Queue userOrderCancelledDlq() { return DlqTopology.dlqFor(ORDER_CANCELLED_QUEUE); }
    @Bean public Queue userOrderCreatedDlq() { return DlqTopology.dlqFor(ORDER_CREATED_QUEUE); }

    @Bean public Binding bDlqUserOrderCompleted(Queue userOrderCompletedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(userOrderCompletedDlq, dlxExchange, ORDER_COMPLETED_QUEUE);
    }
    @Bean public Binding bDlqUserOrderCancelled(Queue userOrderCancelledDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(userOrderCancelledDlq, dlxExchange, ORDER_CANCELLED_QUEUE);
    }
    @Bean public Binding bDlqUserOrderCreated(Queue userOrderCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(userOrderCreatedDlq, dlxExchange, ORDER_CREATED_QUEUE);
    }

    @Bean public Binding bUserOrderCompleted(Queue userOrderCompletedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(userOrderCompletedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_COMPLETED);
    }
    @Bean public Binding bUserOrderCancelled(Queue userOrderCancelledQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(userOrderCancelledQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_CANCELLED);
    }
    @Bean public Binding bUserOrderCreated(Queue userOrderCreatedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(userOrderCreatedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_CREATED);
    }

    private static Queue eventQueue(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", DlqTopology.DLX_NAME)
                .withArgument("x-message-ttl", EVENT_TTL_MILLIS)
                .build();
    }
}
