package kz.foodsave.shared.domain.event.order;

/**
 * Reminder scheduled from an active order. The notification service owns
 * delivery, while order-service remains the source of truth for pickup time.
 */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
public record PickupReminderEvent(
        String orderId,
        String customerId,
        String boxTitle,
        String partnerName,
        String pickupWindowStart,
        String pickupWindowEnd,
        String locale,
        Type type,
        /** Для напоминания заведению «скоро самовывоз» (может быть null в старых сообщениях). */
        String partnerId,
        /** CONFIRMED — ещё не собран, READY — уже собран. */
        String orderStatus
) {
    public PickupReminderEvent(String orderId, String customerId, String boxTitle, String partnerName,
                               String pickupWindowStart, String pickupWindowEnd, String locale, Type type) {
        this(orderId, customerId, boxTitle, partnerName, pickupWindowStart, pickupWindowEnd, locale, type, null, null);
    }

    public enum Type {
        TWO_HOURS_BEFORE_PICKUP,
        FORTY_FIVE_MINUTES_BEFORE_CLOSE,
        /** Заведению «Скоро выдача»: порог задаётся в админке (order.partner_pickup_soon_minutes). */
        PARTNER_PICKUP_SOON
    }
}
