package kz.foodsave.shared.domain.event.order;

import java.math.BigDecimal;

/**
 * Заказ оплачен и подтверждён. Подписи (бокс, заведение, адрес) едут в самом
 * событии: уведомлению нужен человеческий текст, а не uuid заказа.
 */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
public record OrderCreatedEvent(
        String orderId,
        String customerId,
        String partnerId,
        String boxId,
        BigDecimal totalAmount,
        String locale,
        String orderCode,
        String pickupWindowEnd,
        String pickupWindowStart,
        String boxTitle,
        String partnerName,
        String partnerAddress,
        Integer quantity,
        String checkoutId
) {
    public OrderCreatedEvent(String orderId, String customerId, String partnerId, String boxId,
                             BigDecimal totalAmount, String locale, String orderCode, String pickupWindowEnd) {
        this(orderId, customerId, partnerId, boxId, totalAmount, locale, orderCode, pickupWindowEnd,
                null, null, null, null, null, null);
    }
}
