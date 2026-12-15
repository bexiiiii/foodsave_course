package kz.foodsave.adminplatform.config;

import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Очереди движка автоматизаций: события, на которые срабатывают правила. */
@Configuration
public class AutomationTopology {

    public static final String Q_ORDER_CANCELLED = "automation.order.cancelled";
    public static final String Q_ORDER_REVIEWED = "automation.order.reviewed";
    public static final String Q_TICKET_CREATED = "automation.ticket.created";
    public static final String Q_CUSTOMER_CHURN = "automation.customer.churn";

    @Bean public TopicExchange orderEventsForAutomation() { return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false); }
    @Bean public TopicExchange supportEventsForAutomation() { return new TopicExchange(RabbitExchanges.SUPPORT_EVENTS, true, false); }
    @Bean public TopicExchange notificationEventsForAutomation() { return new TopicExchange(RabbitExchanges.NOTIFICATION_EVENTS, true, false); }

    @Bean public Queue automationOrderCancelledQueue() { return DlqTopology.criticalQueue(Q_ORDER_CANCELLED); }
    @Bean public Queue automationOrderReviewedQueue() { return DlqTopology.criticalQueue(Q_ORDER_REVIEWED); }
    @Bean public Queue automationTicketCreatedQueue() { return DlqTopology.criticalQueue(Q_TICKET_CREATED); }
    @Bean public Queue automationCustomerChurnQueue() { return DlqTopology.criticalQueue(Q_CUSTOMER_CHURN); }

    @Bean public Queue automationOrderCancelledDlq() { return DlqTopology.dlqFor(Q_ORDER_CANCELLED); }
    @Bean public Queue automationOrderReviewedDlq() { return DlqTopology.dlqFor(Q_ORDER_REVIEWED); }
    @Bean public Queue automationTicketCreatedDlq() { return DlqTopology.dlqFor(Q_TICKET_CREATED); }
    @Bean public Queue automationCustomerChurnDlq() { return DlqTopology.dlqFor(Q_CUSTOMER_CHURN); }

    @Bean
    public Binding automationOrderCancelledBinding(Queue automationOrderCancelledQueue, TopicExchange orderEventsForAutomation) {
        return BindingBuilder.bind(automationOrderCancelledQueue).to(orderEventsForAutomation).with(RabbitExchanges.Routing.ORDER_CANCELLED);
    }

    @Bean
    public Binding automationOrderReviewedBinding(Queue automationOrderReviewedQueue, TopicExchange orderEventsForAutomation) {
        return BindingBuilder.bind(automationOrderReviewedQueue).to(orderEventsForAutomation).with(RabbitExchanges.Routing.ORDER_REVIEWED);
    }

    @Bean
    public Binding automationTicketCreatedBinding(Queue automationTicketCreatedQueue, TopicExchange supportEventsForAutomation) {
        return BindingBuilder.bind(automationTicketCreatedQueue).to(supportEventsForAutomation).with(RabbitExchanges.Routing.TICKET_CREATED);
    }

    @Bean
    public Binding automationCustomerChurnBinding(Queue automationCustomerChurnQueue, TopicExchange notificationEventsForAutomation) {
        return BindingBuilder.bind(automationCustomerChurnQueue).to(notificationEventsForAutomation)
                .with(RabbitExchanges.Routing.CUSTOMER_REACTIVATION_TRIGGER);
    }

    @Bean
    public Binding automationOrderCancelledDlqBinding(Queue automationOrderCancelledDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(automationOrderCancelledDlq, dlxExchange, Q_ORDER_CANCELLED);
    }

    @Bean
    public Binding automationOrderReviewedDlqBinding(Queue automationOrderReviewedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(automationOrderReviewedDlq, dlxExchange, Q_ORDER_REVIEWED);
    }

    @Bean
    public Binding automationTicketCreatedDlqBinding(Queue automationTicketCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(automationTicketCreatedDlq, dlxExchange, Q_TICKET_CREATED);
    }

    @Bean
    public Binding automationCustomerChurnDlqBinding(Queue automationCustomerChurnDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(automationCustomerChurnDlq, dlxExchange, Q_CUSTOMER_CHURN);
    }
}
