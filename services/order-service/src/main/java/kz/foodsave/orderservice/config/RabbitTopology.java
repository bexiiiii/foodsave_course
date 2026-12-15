package kz.foodsave.orderservice.config;

import kz.foodsave.orderservice.messaging.PaymentEventListeners.OrderPaymentQueues;
import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitTopology {

    @Bean
    public TopicExchange orderEventsExchange() {
        return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false);
    }

    @Bean
    public TopicExchange paymentEventsExchange() {
        return new TopicExchange(RabbitExchanges.PAYMENT_EVENTS, true, false);
    }

    // Отдельные очереди order-service: общие payment.completed/payment.failed
    // слушает notification-service, и на одной очереди события делились бы между ними.

    @Bean public Queue paymentCompletedOrderQueue() {
        return DlqTopology.criticalQueue(OrderPaymentQueues.PAYMENT_COMPLETED);
    }

    @Bean public Queue paymentFailedOrderQueue() {
        return DlqTopology.criticalQueue(OrderPaymentQueues.PAYMENT_FAILED);
    }

    @Bean public Queue paymentCompletedOrderDlq() {
        return DlqTopology.dlqFor(OrderPaymentQueues.PAYMENT_COMPLETED);
    }

    @Bean public Queue paymentFailedOrderDlq() {
        return DlqTopology.dlqFor(OrderPaymentQueues.PAYMENT_FAILED);
    }

    @Bean public Binding bPaymentCompletedOrder(Queue paymentCompletedOrderQueue,
                                                TopicExchange paymentEventsExchange) {
        return BindingBuilder.bind(paymentCompletedOrderQueue)
                .to(paymentEventsExchange).with(RabbitExchanges.Routing.PAYMENT_COMPLETED);
    }

    @Bean public Binding bPaymentFailedOrder(Queue paymentFailedOrderQueue,
                                             TopicExchange paymentEventsExchange) {
        return BindingBuilder.bind(paymentFailedOrderQueue)
                .to(paymentEventsExchange).with(RabbitExchanges.Routing.PAYMENT_FAILED);
    }

    @Bean public Binding bDlqPaymentCompletedOrder(Queue paymentCompletedOrderDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(paymentCompletedOrderDlq, dlxExchange, OrderPaymentQueues.PAYMENT_COMPLETED);
    }

    @Bean public Binding bDlqPaymentFailedOrder(Queue paymentFailedOrderDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(paymentFailedOrderDlq, dlxExchange, OrderPaymentQueues.PAYMENT_FAILED);
    }

    public static final String Q_ORDER_REVIEWED = "order.order.reviewed";

    @Bean public Queue orderReviewedQueue() {
        return DlqTopology.criticalQueue(Q_ORDER_REVIEWED);
    }

    @Bean public Queue orderReviewedDlq() {
        return DlqTopology.dlqFor(Q_ORDER_REVIEWED);
    }

    @Bean public Binding bOrderReviewed(Queue orderReviewedQueue, TopicExchange orderEventsExchange) {
        return BindingBuilder.bind(orderReviewedQueue)
                .to(orderEventsExchange).with("order.reviewed");
    }

    @Bean public Binding bDlqOrderReviewed(Queue orderReviewedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(orderReviewedDlq, dlxExchange, Q_ORDER_REVIEWED);
    }
}
