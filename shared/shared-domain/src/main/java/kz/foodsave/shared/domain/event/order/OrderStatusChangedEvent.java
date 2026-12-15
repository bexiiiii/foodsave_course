package kz.foodsave.shared.domain.event.order;

/**
 * Схема события расширяется, а сервисы выкатываются по одному: потребитель на
 * старой версии не должен падать на новом поле — иначе сообщение бесконечно
 * возвращается в очередь и сжигает CPU.
 */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
public record OrderStatusChangedEvent(
        String orderId,
        String partnerId,
        String customerId,
        String previousStatus,
        String newStatus,
        String boxTitle,
        String partnerName,
        String locale,
        /** Заказ отменили с возвратом денег — уведомлению это важно сказать. */
        Boolean refunded,
        /** Кто отменил: CUSTOMER, PARTNER или SYSTEM (не оплачен вовремя). null — не отмена. */
        String cancelledBy,
        Integer quantity,
        /** Причина отмены заведением — покупателю её показываем в уведомлении. */
        String cancelReason,
        String checkoutId
) {
    public OrderStatusChangedEvent(String orderId, String partnerId, String customerId,
                                   String previousStatus, String newStatus) {
        this(orderId, partnerId, customerId, previousStatus, newStatus, null, null, null, null, null, null, null, null);
    }

    public OrderStatusChangedEvent(String orderId, String partnerId, String customerId,
                                   String previousStatus, String newStatus, String boxTitle,
                                   String partnerName, String locale, Boolean refunded) {
        this(orderId, partnerId, customerId, previousStatus, newStatus, boxTitle, partnerName, locale,
                refunded, null, null, null, null);
    }
}
