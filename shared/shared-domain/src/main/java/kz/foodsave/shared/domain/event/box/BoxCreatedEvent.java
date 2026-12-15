package kz.foodsave.shared.domain.event.box;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Партнёр создал/выложил бокс. Используется analytics-service для трекинга
 * времени выкладывания (heatmap часов/дней публикаций) и notification-service
 * для пуша «Новый бокс рядом» подписчикам зоны.
 */
public record BoxCreatedEvent(
        String boxId,
        String partnerId,
        BigDecimal price,
        int quantity,
        Instant pickupWindowStart,
        Instant pickupWindowEnd,
        Instant createdAt,
        String title,
        String partnerName
) {
    public BoxCreatedEvent(String boxId, String partnerId, BigDecimal price, int quantity,
                           Instant pickupWindowStart, Instant pickupWindowEnd, Instant createdAt) {
        this(boxId, partnerId, price, quantity, pickupWindowStart, pickupWindowEnd, createdAt, null, null);
    }
}
