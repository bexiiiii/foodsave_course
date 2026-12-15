package kz.foodsave.cartservice.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Aggregate-root. Иммутабельный (operations возвращают новую корзину) —
 * упрощает Redis-сериализацию и unit-тесты.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Cart(
        UUID userId,
        List<CartItem> items,
        Instant updatedAt
) {

    public static Cart empty(UUID userId) {
        return new Cart(userId, new ArrayList<>(), Instant.now());
    }

    /**
     * Добавить или мерджить позицию по boxId.
     * Если бокс уже в корзине — quantity складывается.
     */
    public Cart withAddedItem(CartItem newItem, int maxItemsPerUser, int maxQuantityPerItem) {
        List<CartItem> next = new ArrayList<>(items);
        Optional<CartItem> existing = findItem(newItem.boxId());
        if (existing.isPresent()) {
            int idx = next.indexOf(existing.get());
            int newQty = Math.min(maxQuantityPerItem,
                    existing.get().quantity() + newItem.quantity());
            next.set(idx, existing.get().withQuantity(newQty));
        } else {
            if (next.size() >= maxItemsPerUser) {
                throw new IllegalStateException("CART_FULL");
            }
            int qty = Math.min(maxQuantityPerItem, Math.max(1, newItem.quantity()));
            next.add(newItem.withQuantity(qty));
        }
        return new Cart(userId, next, Instant.now());
    }

    public Cart withUpdatedQuantity(UUID boxId, int newQuantity, int maxQuantityPerItem) {
        List<CartItem> next = new ArrayList<>(items);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).boxId().equals(boxId)) {
                if (newQuantity <= 0) {
                    next.remove(i);
                } else {
                    next.set(i, next.get(i).withQuantity(Math.min(maxQuantityPerItem, newQuantity)));
                }
                return new Cart(userId, next, Instant.now());
            }
        }
        throw new IllegalStateException("ITEM_NOT_IN_CART");
    }

    public Cart withoutItem(UUID boxId) {
        List<CartItem> next = new ArrayList<>(items);
        next.removeIf(it -> it.boxId().equals(boxId));
        return new Cart(userId, next, Instant.now());
    }

    public Optional<CartItem> findItem(UUID boxId) {
        return items.stream().filter(i -> i.boxId().equals(boxId)).findFirst();
    }

    public BigDecimal total() {
        return items.stream()
                .map(i -> i.effectivePrice().multiply(BigDecimal.valueOf(i.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public boolean hasUnavailable() {
        return items.stream().anyMatch(i -> Boolean.TRUE.equals(i.unavailable()));
    }

    /** Возвращает items, сгруппированные по partner_id, для multi-partner checkout. */
    public java.util.Map<UUID, List<CartItem>> groupByPartner() {
        return items.stream().collect(java.util.stream.Collectors.groupingBy(CartItem::partnerId));
    }

    /** items как иммутабельный список (от случайных модификаций извне). */
    public List<CartItem> itemsView() {
        return Collections.unmodifiableList(items);
    }
}
