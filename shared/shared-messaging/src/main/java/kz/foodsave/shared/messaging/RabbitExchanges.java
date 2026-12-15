package kz.foodsave.shared.messaging;

public final class RabbitExchanges {

    public static final String ORDER_EVENTS        = "order.events";
    public static final String PARTNER_EVENTS      = "partner.events";
    public static final String NOTIFICATION_EVENTS = "notification.events";
    public static final String AD_EVENTS           = "ad.events";
    public static final String PAYMENT_EVENTS      = "payment.events";
    public static final String DLX_FOODSAVE        = "dlx.foodsave";
    public static final String POS_EVENTS          = "pos.events";
    public static final String BOX_EVENTS          = "box.events";
    public static final String SUPPORT_EVENTS      = "support.events";
    public static final String ADMIN_EVENTS        = "admin.events";

    public static final class Routing {
        public static final String ORDER_CREATED       = "order.created";
        public static final String ORDER_COMPLETED     = "order.completed";
        public static final String ORDER_CANCELLED     = "order.cancelled";
        public static final String PARTNER_APPROVED    = "partner.approved";
        public static final String PAYMENT_COMPLETED   = "payment.completed";
        public static final String PAYMENT_FAILED      = "payment.failed";
        public static final String AD_IMPRESSION       = "ad.impression";
        public static final String POS_MENU_ITEM_SYNCED = "pos.menu.item.synced";
        public static final String POS_CATEGORY_SYNCED  = "pos.category.synced";
        public static final String BOX_CREATED          = "box.created";
        public static final String DISPUTE_OPENED       = "dispute.opened";
        public static final String REFUND_REQUESTED     = "refund.requested";
        public static final String REFUND_APPROVED      = "refund.approved";
        /** Поддержка написала покупателю в обращении — уведомить его во входящих и пушем. */
        public static final String TICKET_SUPPORT_MESSAGE = "ticket.support.message";
        public static final String AUDIT_RECORDED       = "audit.recorded";
        public static final String PARTNER_REGISTERED   = "partner.registered";
        /** Заявка на подключение заведения с публичной формы (partner.events). */
        public static final String PARTNER_APPLICATION_SUBMITTED = "partner.application.submitted";
        public static final String FRAUD_SIGNAL_RAISED  = "fraud.signal.raised";
        public static final String CUSTOMER_REACTIVATION_TRIGGER = "customer.reactivation.trigger";
        /** Новый покупатель (notification.events) — пуш команде. */
        public static final String CUSTOMER_REGISTERED = "customer.registered";
        public static final String PICKUP_REMINDER = "pickup.reminder";
        public static final String PARTNER_EXPOSURE_CHANGED = "partner.exposure.changed";
        public static final String FOODSAVE_FIND_PUBLISHED = "foodsave.find.published";
        /** Покупатель открыл обращение в поддержку (support.events). */
        public static final String TICKET_CREATED       = "ticket.created";
        /** Покупатель ответил в обращении (support.events). */
        public static final String TICKET_CUSTOMER_REPLY = "ticket.customer.reply";
        /** Покупатель оставил отзыв (order.events) — payload: orderId, customerId, partnerId, reviewId, rating, text, boxTitle, status. */
        public static final String ORDER_REVIEWED       = "order.reviewed";
        /** Жалоба на отзыв (order.events). */
        public static final String REVIEW_REPORTED      = "review.reported";
        /** Заведение запросило выплату / выплата сменила статус (payment.events). */
        public static final String PAYOUT_REQUESTED     = "payout.requested";
        public static final String PAYOUT_STATUS_CHANGED = "payout.status.changed";
        /** Синхронизация меню с кассой не удалась (pos.events). */
        public static final String POS_SYNC_FAILED      = "pos.sync.failed";
        /** Бокс распродан — остаток 0 (box.events). */
        public static final String BOX_SOLD_OUT         = "box.sold.out";
        /** Нормализованная запись для «Входящих» админки (admin.events): пишет analytics-service. */
        public static final String ADMIN_INBOX_ITEM     = "admin.inbox.item";
        private Routing() {}
    }

    public static final class Queues {
        public static final String ORDER_CREATED       = "order.created";
        public static final String ORDER_COMPLETED     = "order.completed";
        public static final String ORDER_CANCELLED     = "order.cancelled";
        public static final String PARTNER_APPROVED    = "partner.approved";
        public static final String PAYMENT_COMPLETED   = "payment.completed";
        public static final String PAYMENT_FAILED      = "payment.failed";
        public static final String AD_IMPRESSION_TRACK = "ad.impression.track";
        public static final String NOTIFICATIONS       = "notifications.queue";
        public static final String POS_MENU_ITEM_SYNCED = "pos.menu.item.synced";
        public static final String POS_CATEGORY_SYNCED  = "pos.category.synced";
        private Queues() {}
    }

    private RabbitExchanges() {}
}
