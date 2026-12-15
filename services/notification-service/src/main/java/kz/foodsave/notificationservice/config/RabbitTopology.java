package kz.foodsave.notificationservice.config;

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

    private static final int EVENT_TTL_MILLIS = 86_400_000;

    /** «Заказ собран» — order-service шлёт смену статуса READY с ключом order.status.changed. */
    public static final String ORDER_STATUS_QUEUE = "notification.order.status";
    /** «Новый бокс рядом» для подписчиков зон. */
    public static final String BOX_CREATED_QUEUE = "notification.box.created";
    /** Возвраты и споры — дежурному администратору на телефон. */
    public static final String ADMIN_REFUND_QUEUE = "notification.admin.refund";
    public static final String ADMIN_DISPUTE_QUEUE = "notification.admin.dispute";
    /** Поддержка написала покупателю в обращении — во входящие и пушем. */
    public static final String TICKET_SUPPORT_MESSAGE_QUEUE = "notification.ticket.support-message";
    /** Заведение само зарегистрировалось и ждёт одобрения. */
    public static final String ADMIN_PARTNER_PENDING_QUEUE = "notification.admin.partner-pending";
    /** Заявка «Подключить заведение» с публичной формы. */
    public static final String ADMIN_PARTNER_APPLICATION_QUEUE = "notification.admin.partner-application";
    /** Антифрод поднял сигнал выше порога тревоги. */
    public static final String ADMIN_FRAUD_QUEUE = "notification.admin.fraud";
    /** Покупатель не появлялся 7 или 30 дней — считает analytics-service раз в сутки. */
    public static final String REACTIVATION_TRIGGER_QUEUE = "notification.reactivation.trigger";
    public static final String ADMIN_CUSTOMER_REGISTERED_QUEUE = "notification.admin.customer-registered";
    /** Scheduled order pickup reminders from order-service. */
    public static final String PICKUP_REMINDER_QUEUE = "notification.pickup.reminder";
    public static final String PARTNER_EXPOSURE_QUEUE = "notification.partner.exposure";
    /** Покупатель открыл обращение / ответил в нём — во «Входящие» админки. */
    public static final String ADMIN_TICKET_CREATED_QUEUE = "notification.admin.ticket-created";
    public static final String ADMIN_TICKET_REPLY_QUEUE = "notification.admin.ticket-reply";
    /** Запрос выплаты (админке) и смена статуса выплаты (заведению). */
    public static final String PAYOUT_QUEUE = "notification.payout";
    /** Новый отзыв (заведению) и низкая оценка (админке). */
    public static final String ORDER_REVIEWED_QUEUE = "notification.order.reviewed";
    public static final String REVIEW_REPORTED_QUEUE = "notification.review.reported";
    /** Сбой синхронизации кассы — админке. */
    public static final String POS_SYNC_FAILED_QUEUE = "notification.pos.sync-failed";
    /** Бокс распродан — заведению. */
    public static final String BOX_SOLD_OUT_QUEUE = "notification.box.sold-out";

    /**
     * Ежедневный отчёт команде — собирает analytics-service, сюда приходит готовый текст.
     * Ключа нет в shared RabbitExchanges.Routing: та же строка объявлена в analytics-service.
     */
    public static final String DAILY_REPORT_ROUTING_KEY = "admin.daily.report";
    public static final String ADMIN_DAILY_REPORT_QUEUE = "notification.admin.daily-report";

    @Bean public Queue adminDailyReportQueue() { return eventQueue(ADMIN_DAILY_REPORT_QUEUE); }
    @Bean public Queue adminDailyReportDlq() { return DlqTopology.dlqFor(ADMIN_DAILY_REPORT_QUEUE); }
    @Bean public Binding bDlqAdminDailyReport(Queue adminDailyReportDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminDailyReportDlq, dlxExchange, ADMIN_DAILY_REPORT_QUEUE);
    }
    @Bean public Binding bAdminDailyReport(Queue adminDailyReportQueue, TopicExchange notificationEvents) {
        return BindingBuilder.bind(adminDailyReportQueue).to(notificationEvents).with(DAILY_REPORT_ROUTING_KEY);
    }

    @Bean public TopicExchange posEvents() { return new TopicExchange(RabbitExchanges.POS_EVENTS, true, false); }

    @Bean public Queue adminTicketCreatedQueue() { return eventQueue(ADMIN_TICKET_CREATED_QUEUE); }
    @Bean public Queue adminTicketReplyQueue() { return eventQueue(ADMIN_TICKET_REPLY_QUEUE); }
    @Bean public Queue payoutQueue() { return eventQueue(PAYOUT_QUEUE); }
    @Bean public Queue orderReviewedQueue() { return eventQueue(ORDER_REVIEWED_QUEUE); }
    @Bean public Queue reviewReportedQueue() { return eventQueue(REVIEW_REPORTED_QUEUE); }
    @Bean public Queue posSyncFailedQueue() { return eventQueue(POS_SYNC_FAILED_QUEUE); }
    @Bean public Queue boxSoldOutQueue() { return eventQueue(BOX_SOLD_OUT_QUEUE); }

    @Bean public Queue adminTicketCreatedDlq() { return DlqTopology.dlqFor(ADMIN_TICKET_CREATED_QUEUE); }
    @Bean public Queue adminTicketReplyDlq() { return DlqTopology.dlqFor(ADMIN_TICKET_REPLY_QUEUE); }
    @Bean public Queue payoutDlq() { return DlqTopology.dlqFor(PAYOUT_QUEUE); }
    @Bean public Queue orderReviewedDlq() { return DlqTopology.dlqFor(ORDER_REVIEWED_QUEUE); }
    @Bean public Queue reviewReportedDlq() { return DlqTopology.dlqFor(REVIEW_REPORTED_QUEUE); }
    @Bean public Queue posSyncFailedDlq() { return DlqTopology.dlqFor(POS_SYNC_FAILED_QUEUE); }
    @Bean public Queue boxSoldOutDlq() { return DlqTopology.dlqFor(BOX_SOLD_OUT_QUEUE); }

    @Bean public Binding bDlqAdminTicketCreated(Queue adminTicketCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminTicketCreatedDlq, dlxExchange, ADMIN_TICKET_CREATED_QUEUE);
    }
    @Bean public Binding bDlqAdminTicketReply(Queue adminTicketReplyDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminTicketReplyDlq, dlxExchange, ADMIN_TICKET_REPLY_QUEUE);
    }
    @Bean public Binding bDlqPayout(Queue payoutDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(payoutDlq, dlxExchange, PAYOUT_QUEUE);
    }
    @Bean public Binding bDlqOrderReviewed(Queue orderReviewedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(orderReviewedDlq, dlxExchange, ORDER_REVIEWED_QUEUE);
    }
    @Bean public Binding bDlqReviewReported(Queue reviewReportedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(reviewReportedDlq, dlxExchange, REVIEW_REPORTED_QUEUE);
    }
    @Bean public Binding bDlqPosSyncFailed(Queue posSyncFailedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(posSyncFailedDlq, dlxExchange, POS_SYNC_FAILED_QUEUE);
    }
    @Bean public Binding bDlqBoxSoldOut(Queue boxSoldOutDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(boxSoldOutDlq, dlxExchange, BOX_SOLD_OUT_QUEUE);
    }

    @Bean public Binding bAdminTicketCreated(Queue adminTicketCreatedQueue, TopicExchange supportEvents) {
        return BindingBuilder.bind(adminTicketCreatedQueue).to(supportEvents).with(RabbitExchanges.Routing.TICKET_CREATED);
    }
    @Bean public Binding bAdminTicketReply(Queue adminTicketReplyQueue, TopicExchange supportEvents) {
        return BindingBuilder.bind(adminTicketReplyQueue).to(supportEvents).with(RabbitExchanges.Routing.TICKET_CUSTOMER_REPLY);
    }
    @Bean public Binding bPayoutRequested(Queue payoutQueue, TopicExchange paymentEvents) {
        return BindingBuilder.bind(payoutQueue).to(paymentEvents).with(RabbitExchanges.Routing.PAYOUT_REQUESTED);
    }
    @Bean public Binding bPayoutStatus(Queue payoutQueue, TopicExchange paymentEvents) {
        return BindingBuilder.bind(payoutQueue).to(paymentEvents).with(RabbitExchanges.Routing.PAYOUT_STATUS_CHANGED);
    }
    @Bean public Binding bOrderReviewed(Queue orderReviewedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(orderReviewedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_REVIEWED);
    }
    @Bean public Binding bReviewReported(Queue reviewReportedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(reviewReportedQueue).to(orderEvents).with(RabbitExchanges.Routing.REVIEW_REPORTED);
    }
    @Bean public Binding bPosSyncFailed(Queue posSyncFailedQueue, TopicExchange posEvents) {
        return BindingBuilder.bind(posSyncFailedQueue).to(posEvents).with(RabbitExchanges.Routing.POS_SYNC_FAILED);
    }
    @Bean public Binding bBoxSoldOut(Queue boxSoldOutQueue, TopicExchange boxEvents) {
        return BindingBuilder.bind(boxSoldOutQueue).to(boxEvents).with(RabbitExchanges.Routing.BOX_SOLD_OUT);
    }

    @Bean public TopicExchange orderEvents() { return new TopicExchange(RabbitExchanges.ORDER_EVENTS, true, false); }
    @Bean public TopicExchange paymentEvents() { return new TopicExchange(RabbitExchanges.PAYMENT_EVENTS, true, false); }
    @Bean public TopicExchange partnerEvents() { return new TopicExchange(RabbitExchanges.PARTNER_EVENTS, true, false); }
    @Bean public TopicExchange boxEvents() { return new TopicExchange(RabbitExchanges.BOX_EVENTS, true, false); }
    @Bean public TopicExchange supportEvents() { return new TopicExchange(RabbitExchanges.SUPPORT_EVENTS, true, false); }
    @Bean public TopicExchange adminEvents() { return new TopicExchange(RabbitExchanges.ADMIN_EVENTS, true, false); }
    @Bean public TopicExchange notificationEvents() { return new TopicExchange(RabbitExchanges.NOTIFICATION_EVENTS, true, false); }

    @Bean public Queue adminRefundQueue() { return eventQueue(ADMIN_REFUND_QUEUE); }
    @Bean public Queue adminDisputeQueue() { return eventQueue(ADMIN_DISPUTE_QUEUE); }
    @Bean public Queue ticketSupportMessageQueue() { return eventQueue(TICKET_SUPPORT_MESSAGE_QUEUE); }
    @Bean public Queue ticketSupportMessageDlq() { return DlqTopology.dlqFor(TICKET_SUPPORT_MESSAGE_QUEUE); }
    @Bean public Binding bDlqTicketSupportMessage(Queue ticketSupportMessageDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(ticketSupportMessageDlq, dlxExchange, TICKET_SUPPORT_MESSAGE_QUEUE);
    }
    @Bean public Binding bTicketSupportMessage(Queue ticketSupportMessageQueue, TopicExchange supportEvents) {
        return BindingBuilder.bind(ticketSupportMessageQueue).to(supportEvents)
                .with(RabbitExchanges.Routing.TICKET_SUPPORT_MESSAGE);
    }
    @Bean public Queue adminPartnerPendingQueue() { return eventQueue(ADMIN_PARTNER_PENDING_QUEUE); }
    @Bean public Queue adminFraudQueue() { return eventQueue(ADMIN_FRAUD_QUEUE); }
    @Bean public Queue adminPartnerApplicationQueue() { return eventQueue(ADMIN_PARTNER_APPLICATION_QUEUE); }
    @Bean public Queue adminPartnerApplicationDlq() { return DlqTopology.dlqFor(ADMIN_PARTNER_APPLICATION_QUEUE); }
    @Bean public Binding bDlqAdminPartnerApplication(Queue adminPartnerApplicationDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminPartnerApplicationDlq, dlxExchange, ADMIN_PARTNER_APPLICATION_QUEUE);
    }
    @Bean public Binding bAdminPartnerApplication(Queue adminPartnerApplicationQueue, TopicExchange partnerEvents) {
        return BindingBuilder.bind(adminPartnerApplicationQueue).to(partnerEvents)
                .with(RabbitExchanges.Routing.PARTNER_APPLICATION_SUBMITTED);
    }
    @Bean public Queue adminCustomerRegisteredQueue() { return eventQueue(ADMIN_CUSTOMER_REGISTERED_QUEUE); }
    @Bean public Queue adminCustomerRegisteredDlq() { return DlqTopology.dlqFor(ADMIN_CUSTOMER_REGISTERED_QUEUE); }
    @Bean public Binding bDlqAdminCustomerRegistered(Queue adminCustomerRegisteredDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminCustomerRegisteredDlq, dlxExchange, ADMIN_CUSTOMER_REGISTERED_QUEUE);
    }
    @Bean public Binding bAdminCustomerRegistered(Queue adminCustomerRegisteredQueue, TopicExchange notificationEvents) {
        return BindingBuilder.bind(adminCustomerRegisteredQueue).to(notificationEvents)
                .with(RabbitExchanges.Routing.CUSTOMER_REGISTERED);
    }
    @Bean public Queue reactivationTriggerQueue() { return eventQueue(REACTIVATION_TRIGGER_QUEUE); }
    @Bean public Queue pickupReminderQueue() { return eventQueue(PICKUP_REMINDER_QUEUE); }
    @Bean public Queue partnerExposureQueue() { return eventQueue(PARTNER_EXPOSURE_QUEUE); }
    @Bean public Queue adminRefundDlq() { return DlqTopology.dlqFor(ADMIN_REFUND_QUEUE); }
    @Bean public Queue adminDisputeDlq() { return DlqTopology.dlqFor(ADMIN_DISPUTE_QUEUE); }
    @Bean public Queue adminPartnerPendingDlq() { return DlqTopology.dlqFor(ADMIN_PARTNER_PENDING_QUEUE); }
    @Bean public Queue adminFraudDlq() { return DlqTopology.dlqFor(ADMIN_FRAUD_QUEUE); }
    @Bean public Queue reactivationTriggerDlq() { return DlqTopology.dlqFor(REACTIVATION_TRIGGER_QUEUE); }
    @Bean public Queue pickupReminderDlq() { return DlqTopology.dlqFor(PICKUP_REMINDER_QUEUE); }
    @Bean public Queue partnerExposureDlq() { return DlqTopology.dlqFor(PARTNER_EXPOSURE_QUEUE); }
    @Bean public Binding bDlqAdminRefund(Queue adminRefundDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminRefundDlq, dlxExchange, ADMIN_REFUND_QUEUE);
    }
    @Bean public Binding bDlqAdminDispute(Queue adminDisputeDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminDisputeDlq, dlxExchange, ADMIN_DISPUTE_QUEUE);
    }
    @Bean public Binding bDlqAdminPartnerPending(Queue adminPartnerPendingDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminPartnerPendingDlq, dlxExchange, ADMIN_PARTNER_PENDING_QUEUE);
    }
    @Bean public Binding bDlqAdminFraud(Queue adminFraudDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminFraudDlq, dlxExchange, ADMIN_FRAUD_QUEUE);
    }
    @Bean public Binding bAdminRefund(Queue adminRefundQueue, TopicExchange supportEvents) {
        return BindingBuilder.bind(adminRefundQueue).to(supportEvents)
                .with(RabbitExchanges.Routing.REFUND_REQUESTED);
    }
    @Bean public Binding bAdminDispute(Queue adminDisputeQueue, TopicExchange supportEvents) {
        return BindingBuilder.bind(adminDisputeQueue).to(supportEvents)
                .with(RabbitExchanges.Routing.DISPUTE_OPENED);
    }
    @Bean public Binding bAdminPartnerPending(Queue adminPartnerPendingQueue, TopicExchange partnerEvents) {
        return BindingBuilder.bind(adminPartnerPendingQueue).to(partnerEvents)
                .with(RabbitExchanges.Routing.PARTNER_REGISTERED);
    }
    @Bean public Binding bAdminFraud(Queue adminFraudQueue, TopicExchange adminEvents) {
        return BindingBuilder.bind(adminFraudQueue).to(adminEvents)
                .with(RabbitExchanges.Routing.FRAUD_SIGNAL_RAISED);
    }
    @Bean public Binding bDlqReactivationTrigger(Queue reactivationTriggerDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(reactivationTriggerDlq, dlxExchange, REACTIVATION_TRIGGER_QUEUE);
    }
    @Bean public Binding bDlqPickupReminder(Queue pickupReminderDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(pickupReminderDlq, dlxExchange, PICKUP_REMINDER_QUEUE);
    }
    @Bean public Binding bDlqPartnerExposure(Queue partnerExposureDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(partnerExposureDlq, dlxExchange, PARTNER_EXPOSURE_QUEUE);
    }
    @Bean public Binding bReactivationTrigger(Queue reactivationTriggerQueue, TopicExchange notificationEvents) {
        return BindingBuilder.bind(reactivationTriggerQueue).to(notificationEvents)
                .with(RabbitExchanges.Routing.CUSTOMER_REACTIVATION_TRIGGER);
    }
    @Bean public Binding bPickupReminder(Queue pickupReminderQueue, TopicExchange notificationEvents) {
        return BindingBuilder.bind(pickupReminderQueue).to(notificationEvents)
                .with(RabbitExchanges.Routing.PICKUP_REMINDER);
    }
    @Bean public Binding bPartnerExposure(Queue partnerExposureQueue, TopicExchange adminEvents) {
        return BindingBuilder.bind(partnerExposureQueue).to(adminEvents)
                .with(RabbitExchanges.Routing.PARTNER_EXPOSURE_CHANGED);
    }

    @Bean public Queue orderStatusQueue() { return eventQueue(ORDER_STATUS_QUEUE); }
    @Bean public Queue boxCreatedQueue() { return eventQueue(BOX_CREATED_QUEUE); }
    @Bean public Queue orderStatusDlq() { return DlqTopology.dlqFor(ORDER_STATUS_QUEUE); }
    @Bean public Queue boxCreatedDlq() { return DlqTopology.dlqFor(BOX_CREATED_QUEUE); }
    @Bean public Binding bDlqOrderStatus(Queue orderStatusDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(orderStatusDlq, dlxExchange, ORDER_STATUS_QUEUE);
    }
    @Bean public Binding bDlqBoxCreated(Queue boxCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(boxCreatedDlq, dlxExchange, BOX_CREATED_QUEUE);
    }
    @Bean public Binding bOrderStatus(Queue orderStatusQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(orderStatusQueue).to(orderEvents).with("order.status.changed");
    }
    @Bean public Binding bBoxCreated(Queue boxCreatedQueue, TopicExchange boxEvents) {
        return BindingBuilder.bind(boxCreatedQueue).to(boxEvents).with(RabbitExchanges.Routing.BOX_CREATED);
    }

    // Все consumer-очереди — критичные: при ошибках идут в dlx.foodsave с routing-key <queue>.dlq
    @Bean public Queue orderCreatedQueue() { return eventQueue(RabbitExchanges.Queues.ORDER_CREATED); }
    @Bean public Queue orderCompletedQueue() { return eventQueue(RabbitExchanges.Queues.ORDER_COMPLETED); }
    @Bean public Queue orderCancelledQueue() { return eventQueue(RabbitExchanges.Queues.ORDER_CANCELLED); }
    @Bean public Queue paymentFailedQueue() { return eventQueue(RabbitExchanges.Queues.PAYMENT_FAILED); }
    @Bean public Queue partnerApprovedQueue() { return eventQueue(RabbitExchanges.Queues.PARTNER_APPROVED); }

    private static Queue eventQueue(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", DlqTopology.DLX_NAME)
                .withArgument("x-message-ttl", EVENT_TTL_MILLIS)
                .build();
    }

    // DLQ для каждой критичной очереди (объявление + binding)
    @Bean public Queue orderCreatedDlq() { return DlqTopology.dlqFor(RabbitExchanges.Queues.ORDER_CREATED); }
    @Bean public Queue orderCompletedDlq() { return DlqTopology.dlqFor(RabbitExchanges.Queues.ORDER_COMPLETED); }
    @Bean public Queue orderCancelledDlq() { return DlqTopology.dlqFor(RabbitExchanges.Queues.ORDER_CANCELLED); }
    @Bean public Queue paymentFailedDlq() { return DlqTopology.dlqFor(RabbitExchanges.Queues.PAYMENT_FAILED); }
    @Bean public Queue partnerApprovedDlq() { return DlqTopology.dlqFor(RabbitExchanges.Queues.PARTNER_APPROVED); }

    @Bean public Binding bDlqOrderCreated(Queue orderCreatedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(orderCreatedDlq, dlxExchange, RabbitExchanges.Queues.ORDER_CREATED);
    }
    @Bean public Binding bDlqOrderCompleted(Queue orderCompletedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(orderCompletedDlq, dlxExchange, RabbitExchanges.Queues.ORDER_COMPLETED);
    }
    @Bean public Binding bDlqOrderCancelled(Queue orderCancelledDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(orderCancelledDlq, dlxExchange, RabbitExchanges.Queues.ORDER_CANCELLED);
    }
    @Bean public Binding bDlqPaymentFailed(Queue paymentFailedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(paymentFailedDlq, dlxExchange, RabbitExchanges.Queues.PAYMENT_FAILED);
    }
    @Bean public Binding bDlqPartnerApproved(Queue partnerApprovedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(partnerApprovedDlq, dlxExchange, RabbitExchanges.Queues.PARTNER_APPROVED);
    }

    @Bean public Binding b1(Queue orderCreatedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(orderCreatedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_CREATED);
    }
    @Bean public Binding b2(Queue orderCompletedQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(orderCompletedQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_COMPLETED);
    }
    @Bean public Binding b3(Queue orderCancelledQueue, TopicExchange orderEvents) {
        return BindingBuilder.bind(orderCancelledQueue).to(orderEvents).with(RabbitExchanges.Routing.ORDER_CANCELLED);
    }
    @Bean public Binding b4(Queue paymentFailedQueue, TopicExchange paymentEvents) {
        return BindingBuilder.bind(paymentFailedQueue).to(paymentEvents).with(RabbitExchanges.Routing.PAYMENT_FAILED);
    }
    @Bean public Binding b5(Queue partnerApprovedQueue, TopicExchange partnerEvents) {
        return BindingBuilder.bind(partnerApprovedQueue).to(partnerEvents).with(RabbitExchanges.Routing.PARTNER_APPROVED);
    }
}
