package kz.foodsave.adminplatform.domain;

/**
 * Когда срабатывает правило.
 *
 * <p>По событию: ORDER_NO_SHOW, PARTNER_CANCELLED, NEW_REVIEW, PARTNER_RATING, TICKET_CREATED,
 * CUSTOMER_CHURN. По расписанию (раз в день после заданного времени): INACTIVITY_DAYS, BOX_UNSOLD.
 * BOX_LOW_STOCK, REFUND_RATE и SCHEDULE — из первой версии конструктора, движок их не исполняет.</p>
 */
public enum TriggerType {
    BOX_LOW_STOCK,
    /** Средняя оценка заведения после нового отзыва (review-service). */
    PARTNER_RATING,
    /** Заведение без заказов N дней. */
    INACTIVITY_DAYS,
    REFUND_RATE,
    SCHEDULE,
    /** Покупатель не пришёл за заказом. */
    ORDER_NO_SHOW,
    /** Заведение отменило заказ. */
    PARTNER_CANCELLED,
    /** Новый отзыв. */
    NEW_REVIEW,
    /** Боксы не проданы к заданному времени. */
    BOX_UNSOLD,
    /** Покупатель перестал заказывать (7 или 30 дней без заказов — analytics). */
    CUSTOMER_CHURN,
    /** Покупатель открыл обращение в поддержку. */
    TICKET_CREATED;

    public boolean scheduled() {
        return this == INACTIVITY_DAYS || this == BOX_UNSOLD;
    }

    public boolean supported() {
        return this != BOX_LOW_STOCK && this != REFUND_RATE && this != SCHEDULE;
    }
}
