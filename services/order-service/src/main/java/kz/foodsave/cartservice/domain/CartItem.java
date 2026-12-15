package kz.foodsave.cartservice.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Позиция корзины. price/title — снапшот на момент добавления.
 * unavailable / priceChanged выставляются при revalidation на GET /cart
 * и НЕ персистятся обратно в Redis (вычисляются на лету).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CartItem(
        UUID boxId,
        UUID partnerId,
        int quantity,
        BigDecimal priceSnapshot,
        String titleSnapshot,
        Boolean unavailable,
        String unavailableReason,
        Boolean priceChanged,
        BigDecimal currentPrice,
        /** Фото бокса. Раньше корзина его не хранила, и позиции были без картинок. */
        String imageUrl,
        /** Сколько ещё можно докупить — не персистится, приходит с проверкой. */
        Integer quantityAvailable
) {
    public CartItem(UUID boxId, UUID partnerId, int quantity, BigDecimal priceSnapshot, String titleSnapshot,
                    Boolean unavailable, String unavailableReason, Boolean priceChanged, BigDecimal currentPrice) {
        this(boxId, partnerId, quantity, priceSnapshot, titleSnapshot,
                unavailable, unavailableReason, priceChanged, currentPrice, null, null);
    }

    public CartItem withQuantity(int newQuantity) {
        return new CartItem(boxId, partnerId, newQuantity, priceSnapshot, titleSnapshot,
                unavailable, unavailableReason, priceChanged, currentPrice, imageUrl, quantityAvailable);
    }

    public CartItem withImage(String url) {
        return new CartItem(boxId, partnerId, quantity, priceSnapshot, titleSnapshot,
                unavailable, unavailableReason, priceChanged, currentPrice,
                url == null || url.isBlank() ? imageUrl : url, quantityAvailable);
    }

    public CartItem withValidation(boolean unavailable, String reason,
                                   boolean priceChanged, BigDecimal currentPrice) {
        return new CartItem(boxId, partnerId, quantity, priceSnapshot, titleSnapshot,
                unavailable ? Boolean.TRUE : null,
                unavailable ? reason : null,
                priceChanged ? Boolean.TRUE : null,
                priceChanged ? currentPrice : null,
                imageUrl, quantityAvailable);
    }

    public CartItem withStock(Integer available) {
        return new CartItem(boxId, partnerId, quantity, priceSnapshot, titleSnapshot,
                unavailable, unavailableReason, priceChanged, currentPrice, imageUrl, available);
    }

    /** Цена для отображения total — актуальная при priceChanged, иначе snapshot. */
    public BigDecimal effectivePrice() {
        return Boolean.TRUE.equals(priceChanged) && currentPrice != null
                ? currentPrice
                : priceSnapshot;
    }
}
