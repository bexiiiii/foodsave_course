package kz.foodsave.analyticsservice.config;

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
    public TopicExchange orderEvents() {
        return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false);
    }

    @Bean
    public TopicExchange boxEvents() {
        return new TopicExchange(RabbitExchanges.BOX_EVENTS, true, false);
    }

    @Bean
    public TopicExchange partnerEvents() {
        return new TopicExchange(RabbitExchanges.PARTNER_EVENTS, true, false);
    }

    /** Сюда публикуется customer.reactivation.trigger — notification-service слушает сам. */
    @Bean
    public TopicExchange notificationEvents() {
        return new TopicExchange(RabbitExchanges.NOTIFICATION_EVENTS, true, false);
    }

    /** Сюда notification-service кладёт нормализованные события для «Входящих» админки. */
    @Bean
    public TopicExchange adminEvents() {
        return new TopicExchange(RabbitExchanges.ADMIN_EVENTS, true, false);
    }

    /** Дошедшие пуши покупателям (notification.events, push.sent) — для отчёта по кампаниям. */
    public static final String PUSH_SENT_QUEUE = "analytics.push.sent";
    public static final String PUSH_SENT_ROUTING = "push.sent";
    @Bean public Queue analyticsPushSentQueue() { return DlqTopology.criticalQueue(PUSH_SENT_QUEUE); }
    @Bean public Queue analyticsPushSentDlq() { return DlqTopology.dlqFor(PUSH_SENT_QUEUE); }
    @Bean public Binding bAnalyticsPushSent(Queue analyticsPushSentQueue, TopicExchange notificationEvents) {
        return BindingBuilder.bind(analyticsPushSentQueue).to(notificationEvents).with(PUSH_SENT_ROUTING);
    }
    @Bean public Binding bDlqPushSent(Queue analyticsPushSentDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsPushSentDlq, dlxExchange, PUSH_SENT_QUEUE);
    }

    /** Покупатель выключил маркетинговые пуши (notification.events, customer.push.unsubscribed). */
    public static final String PUSH_UNSUBSCRIBED_QUEUE = "analytics.push.unsubscribed";
    public static final String PUSH_UNSUBSCRIBED_ROUTING = "customer.push.unsubscribed";
    @Bean public Queue analyticsPushUnsubscribedQueue() { return DlqTopology.criticalQueue(PUSH_UNSUBSCRIBED_QUEUE); }
    @Bean public Queue analyticsPushUnsubscribedDlq() { return DlqTopology.dlqFor(PUSH_UNSUBSCRIBED_QUEUE); }
    @Bean public Binding bAnalyticsPushUnsubscribed(Queue analyticsPushUnsubscribedQueue, TopicExchange notificationEvents) {
        return BindingBuilder.bind(analyticsPushUnsubscribedQueue).to(notificationEvents).with(PUSH_UNSUBSCRIBED_ROUTING);
    }
    @Bean public Binding bDlqPushUnsubscribed(Queue analyticsPushUnsubscribedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsPushUnsubscribedDlq, dlxExchange, PUSH_UNSUBSCRIBED_QUEUE);
    }

    public static final String ADMIN_INBOX_QUEUE = "analytics.admin.inbox";
    @Bean public Queue analyticsAdminInboxQueue() { return DlqTopology.criticalQueue(ADMIN_INBOX_QUEUE); }
    @Bean public Queue analyticsAdminInboxDlq() { return DlqTopology.dlqFor(ADMIN_INBOX_QUEUE); }
    @Bean public Binding bAnalyticsAdminInbox(Queue analyticsAdminInboxQueue, TopicExchange adminEvents) {
        return BindingBuilder.bind(analyticsAdminInboxQueue).to(adminEvents)
                .with(RabbitExchanges.Routing.ADMIN_INBOX_ITEM);
    }
    @Bean public Binding bDlqAdminInbox(Queue analyticsAdminInboxDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsAdminInboxDlq, dlxExchange, ADMIN_INBOX_QUEUE);
    }

    @Bean public Queue analyticsPartnerApprovedQueue() { return DlqTopology.criticalQueue("analytics.partner.approved"); }
    @Bean public Queue analyticsPartnerApprovedDlq() { return DlqTopology.dlqFor("analytics.partner.approved"); }

    @Bean public Binding bAnalyticsPartnerApproved(Queue analyticsPartnerApprovedQueue, TopicExchange partnerEvents) {
        return BindingBuilder.bind(analyticsPartnerApprovedQueue).to(partnerEvents)
                .with(RabbitExchanges.Routing.PARTNER_APPROVED);
    }
    @Bean public Binding bDlqPartnerApproved(Queue analyticsPartnerApprovedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsPartnerApprovedDlq, dlxExchange, "analytics.partner.approved");
    }

    @Bean public Queue analyticsCreatedQueue()   { return DlqTopology.criticalQueue("analytics.order.created"); }
    @Bean public Queue analyticsCompletedQueue() { return DlqTopology.criticalQueue("analytics.order.completed"); }
    @Bean public Queue analyticsCancelledQueue() { return DlqTopology.criticalQueue("analytics.order.cancelled"); }
    @Bean public Queue analyticsBoxCreatedQueue() { return DlqTopology.criticalQueue("analytics.box.created"); }

    @Bean public Queue analyticsCreatedDlq()   { return DlqTopology.dlqFor("analytics.order.created"); }
    @Bean public Queue analyticsCompletedDlq() { return DlqTopology.dlqFor("analytics.order.completed"); }
    @Bean public Queue analyticsCancelledDlq() { return DlqTopology.dlqFor("analytics.order.cancelled"); }
    @Bean public Queue analyticsBoxCreatedDlq() { return DlqTopology.dlqFor("analytics.box.created"); }

    @Bean public Binding bAnalyticsCreated(Queue analyticsCreatedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(analyticsCreatedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_CREATED);
    }
    @Bean public Binding bAnalyticsCompleted(Queue analyticsCompletedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(analyticsCompletedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_COMPLETED);
    }
    @Bean public Binding bAnalyticsCancelled(Queue analyticsCancelledQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(analyticsCancelledQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_CANCELLED);
    }
    @Bean public Binding bAnalyticsBoxCreated(Queue analyticsBoxCreatedQueue, TopicExchange boxEvents) {
        return BindingBuilder.bind(analyticsBoxCreatedQueue).to(boxEvents).with(RabbitExchanges.Routing.BOX_CREATED);
    }

    @Bean public Binding bDlqCreated(Queue analyticsCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsCreatedDlq, dlxExchange, "analytics.order.created");
    }
    @Bean public Binding bDlqCompleted(Queue analyticsCompletedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsCompletedDlq, dlxExchange, "analytics.order.completed");
    }
    @Bean public Binding bDlqCancelled(Queue analyticsCancelledDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsCancelledDlq, dlxExchange, "analytics.order.cancelled");
    }
    @Bean public Binding bDlqBoxCreated(Queue analyticsBoxCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(analyticsBoxCreatedDlq, dlxExchange, "analytics.box.created");
    }
}
