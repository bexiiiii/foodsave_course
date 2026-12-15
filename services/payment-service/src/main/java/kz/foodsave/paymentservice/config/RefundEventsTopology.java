package kz.foodsave.paymentservice.config;

import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Подписка payment-service на support.events/refund.approved — исполнение возврата денег.
 */
@Configuration
public class RefundEventsTopology {

    public static final String Q_REFUND_APPROVED = "payment.refund.approved";

    @Bean
    public TopicExchange supportEventsExchangeRef() {
        return new TopicExchange(RabbitExchanges.SUPPORT_EVENTS, true, false);
    }

    @Bean
    public Queue paymentRefundApprovedQueue() {
        return QueueBuilder.durable(Q_REFUND_APPROVED)
                .withArgument("x-dead-letter-exchange", RabbitExchanges.DLX_FOODSAVE)
                .withArgument("x-dead-letter-routing-key", Q_REFUND_APPROVED + ".dlq")
                .build();
    }

    @Bean
    public Binding paymentRefundApprovedBinding() {
        return BindingBuilder.bind(paymentRefundApprovedQueue())
                .to(supportEventsExchangeRef()).with(RabbitExchanges.Routing.REFUND_APPROVED);
    }
}
