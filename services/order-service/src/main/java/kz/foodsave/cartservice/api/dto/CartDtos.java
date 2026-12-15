package kz.foodsave.cartservice.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import kz.foodsave.cartservice.domain.Cart;
import kz.foodsave.cartservice.domain.CartItem;
import tools.jackson.databind.annotation.JsonSerialize;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class CartDtos {
    private CartDtos() {}

    public record AddItemRequest(
            @NotNull UUID boxId,
            @Positive int quantity
    ) {}

    public record UpdateQuantityRequest(@Min(0) int quantity) {}

    public record CartItemResponse(
            UUID boxId,
            UUID partnerId,
            int quantity,
            BigDecimal priceSnapshot,
            String titleSnapshot,
            boolean unavailable,
            String unavailableReason,
            boolean priceChanged,
            BigDecimal currentPrice,
            /** Фото бокса для строки корзины. */
            String imageUrl,
            /** Сколько ещё есть в наличии — ограничение для кнопки «+». */
            Integer quantityAvailable,
            /** Человеческая причина недоступности для подписи под позицией. */
            String unavailableText
    ) {
        public static CartItemResponse from(CartItem i) {
            return new CartItemResponse(
                    i.boxId(), i.partnerId(), i.quantity(),
                    i.priceSnapshot(), i.titleSnapshot(),
                    Boolean.TRUE.equals(i.unavailable()),
                    i.unavailableReason(),
                    Boolean.TRUE.equals(i.priceChanged()),
                    i.currentPrice(),
                    i.imageUrl(),
                    i.quantityAvailable(),
                    unavailableText(i.unavailableReason()));
        }

        public static String unavailableText(String reason) {
            if (reason == null) return null;
            return switch (reason) {
                case "sold_out" -> "Разобрали — боксов не осталось";
                case "archived", "unavailable", "unknown" -> "Бокс больше не продаётся";
                case "partner_inactive" -> "Заведение сейчас не принимает заказы";
                case "pickup_window_expired" -> "Время выдачи закончилось";
                case "quantity_changed" -> "Осталось меньше, чем в корзине — уменьшите количество";
                default -> "Недоступно";
            };
        }
    }

    /**
     * Серверно посчитанные суммы корзины (клиент не доверенный).
     * Все значения в валюте `currency` (по умолчанию "KZT").
     */
    public record Totals(
            BigDecimal subtotal,            // sum(effectivePrice * qty) по доступным позициям
            BigDecimal discount,            // промокод (cart-level)
            BigDecimal loyaltyDiscount,     // отдельный пункт UI
            BigDecimal platformFee,         // 0 — комиссию платит партнёр (см. §6)
            BigDecimal total,               // итог к оплате
            String currency,
            BigDecimal savedVsOriginal      // null если у бокса нет originalPrice
    ) {}

    /** Причина, по которой checkout заблокирован. Фронт показывает баннер. */
    public record Blocker(String code, UUID boxId, String message) {}

    public record CartResponse(
            UUID userId,
            List<CartItemResponse> items,
            BigDecimal total,                          // back-compat, == totals.total
            Totals totals,
            List<Blocker> blockers,
            long ttlSeconds,
            boolean hasUnavailable,
            @JsonSerialize(using = UtcInstantJson.class) Instant updatedAt,
            boolean guest,                             // true для guest-cart ответов
            /** Можно жать «Оформить»: есть позиции и все доступны. */
            boolean canCheckout,
            /** Сколько позиций недоступно — для плашки «Исправить корзину». */
            int unavailableCount
    ) {
        public static CartResponse from(Cart c, long ttlSeconds) {
            return build(c, ttlSeconds, false);
        }

        public static CartResponse fromGuest(Cart c, long ttlSeconds) {
            return build(c, ttlSeconds, true);
        }

        private static CartResponse build(Cart c, long ttlSeconds, boolean guest) {
            List<CartItemResponse> items = c.items().stream().map(CartItemResponse::from).toList();
            BigDecimal subtotal = c.items().stream()
                    .filter(i -> !Boolean.TRUE.equals(i.unavailable()))
                    .map(i -> i.effectivePrice().multiply(BigDecimal.valueOf(i.quantity())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal total = subtotal;
            Totals totals = new Totals(
                    subtotal,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    total,
                    "KZT",
                    null
            );
            List<Blocker> blockers = new ArrayList<>();
            Set<UUID> seenPartners = new LinkedHashSet<>();
            for (CartItem it : c.items()) {
                seenPartners.add(it.partnerId());
                if (Boolean.TRUE.equals(it.unavailable())) {
                    String r = it.unavailableReason() == null ? "unknown" : it.unavailableReason();
                    String code = switch (r) {
                        case "sold_out" -> "BOX_SOLD_OUT";
                        case "archived" -> "BOX_UNAVAILABLE";
                        case "partner_inactive" -> "PARTNER_INACTIVE";
                        case "pickup_window_expired" -> "PICKUP_WINDOW_PASSED";
                        case "quantity_changed" -> "QUANTITY_CHANGED";
                        default -> "BOX_UNAVAILABLE";
                    };
                    String text = CartItemResponse.unavailableText(r);
                    blockers.add(new Blocker(code, it.boxId(),
                            it.titleSnapshot() == null ? text : (it.titleSnapshot() + ": " + text)));
                }
            }
            int unavailable = (int) c.items().stream().filter(i -> Boolean.TRUE.equals(i.unavailable())).count();
            return new CartResponse(
                    c.userId(), items, total, totals, blockers,
                    ttlSeconds, c.hasUnavailable(), c.updatedAt(), guest,
                    !c.items().isEmpty() && unavailable == 0, unavailable
            );
        }
    }

    /** Guest-cart init: ответ — id корзины + signed JWT-токен. */
    public record GuestCartInitResponse(UUID guestCartId, String token,
                                        @JsonSerialize(using = UtcInstantJson.class) Instant expiresAt) {}

    /** Merge запрос — после успешного login/register фронт отправляет guest token. */
    public record MergeRequest(@NotBlank String guestToken) {}

    public record CheckoutResponse(
            List<UUID> orderIds,
            List<CheckoutOrder> orders,
            BigDecimal totalCharged,
            List<UUID> failedPartners   // если был partial failure после retry
    ) {}

    public record CheckoutOrder(UUID orderId, UUID partnerId, String paymentUrl,
                                BigDecimal totalAmount) {}
}
