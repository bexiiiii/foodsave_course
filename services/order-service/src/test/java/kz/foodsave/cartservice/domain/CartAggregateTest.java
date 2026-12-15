package kz.foodsave.cartservice.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CartAggregateTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID partnerA = UUID.randomUUID();
    private final UUID partnerB = UUID.randomUUID();

    private CartItem item(UUID partnerId, int qty, String priceStr) {
        return new CartItem(UUID.randomUUID(), partnerId, qty, new BigDecimal(priceStr),
                "Box", null, null, null, null);
    }

    @Test
    void empty_hasZeroItemsAndTotal() {
        Cart cart = Cart.empty(userId);
        assertThat(cart.items()).isEmpty();
        assertThat(cart.total()).isEqualByComparingTo("0");
        assertThat(cart.hasUnavailable()).isFalse();
    }

    @Test
    void withAddedItem_addsNewItem() {
        Cart cart = Cart.empty(userId).withAddedItem(item(partnerA, 1, "100"), 20, 20);
        assertThat(cart.items()).hasSize(1);
        assertThat(cart.total()).isEqualByComparingTo("100");
    }

    @Test
    void withAddedItem_mergesSameBoxId_capsAtMaxQuantity() {
        CartItem same = new CartItem(UUID.randomUUID(), partnerA, 5, new BigDecimal("100"),
                "Box", null, null, null, null);
        Cart cart = Cart.empty(userId).withAddedItem(same, 20, 10);
        // повторно добавляем тот же boxId с qty=10 → итог должен быть min(10, 5+10) = 10
        cart = cart.withAddedItem(same.withQuantity(10), 20, 10);
        assertThat(cart.items()).hasSize(1);
        assertThat(cart.items().get(0).quantity()).isEqualTo(10);
    }

    @Test
    void withAddedItem_throwsCartFullAtMaxItems() {
        Cart cart = Cart.empty(userId);
        for (int i = 0; i < 3; i++) {
            cart = cart.withAddedItem(item(partnerA, 1, "100"), 3, 20);
        }
        Cart finalCart = cart;
        assertThatThrownBy(() -> finalCart.withAddedItem(item(partnerB, 1, "100"), 3, 20))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("CART_FULL");
    }

    @Test
    void withUpdatedQuantity_zeroRemovesItem() {
        CartItem it = item(partnerA, 2, "100");
        Cart cart = Cart.empty(userId).withAddedItem(it, 20, 20);
        cart = cart.withUpdatedQuantity(it.boxId(), 0, 20);
        assertThat(cart.items()).isEmpty();
    }

    @Test
    void withUpdatedQuantity_throwsWhenItemMissing() {
        Cart cart = Cart.empty(userId);
        assertThatThrownBy(() -> cart.withUpdatedQuantity(UUID.randomUUID(), 1, 20))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("ITEM_NOT_IN_CART");
    }

    @Test
    void withoutItem_removesByBoxId() {
        CartItem a = item(partnerA, 1, "100");
        CartItem b = item(partnerB, 2, "200");
        Cart cart = Cart.empty(userId).withAddedItem(a, 20, 20).withAddedItem(b, 20, 20);
        cart = cart.withoutItem(a.boxId());
        assertThat(cart.items()).hasSize(1);
        assertThat(cart.items().get(0).boxId()).isEqualTo(b.boxId());
    }

    @Test
    void total_sumsQuantityTimesPrice_acrossPartners() {
        CartItem a = item(partnerA, 2, "100");   // 200
        CartItem b = item(partnerB, 3, "50");    // 150
        Cart cart = Cart.empty(userId).withAddedItem(a, 20, 20).withAddedItem(b, 20, 20);
        assertThat(cart.total()).isEqualByComparingTo("350");
    }

    @Test
    void hasUnavailable_detectedFromValidationFlag() {
        CartItem fresh = item(partnerA, 1, "100");
        CartItem stale = fresh.withValidation(true, "sold_out", false, null);
        Cart cart = new Cart(userId, List.of(stale), java.time.Instant.now());
        assertThat(cart.hasUnavailable()).isTrue();
    }

    @Test
    void groupByPartner_splitsItemsForMultiPartnerCheckout() {
        CartItem a1 = item(partnerA, 1, "100");
        CartItem a2 = item(partnerA, 2, "50");
        CartItem b1 = item(partnerB, 3, "30");
        Cart cart = Cart.empty(userId)
                .withAddedItem(a1, 20, 20)
                .withAddedItem(a2, 20, 20)
                .withAddedItem(b1, 20, 20);

        var grouped = cart.groupByPartner();
        assertThat(grouped).hasSize(2);
        assertThat(grouped.get(partnerA)).hasSize(2);
        assertThat(grouped.get(partnerB)).hasSize(1);
    }

    @Test
    void effectivePrice_prefersCurrentWhenPriceChanged() {
        CartItem snapshot = new CartItem(UUID.randomUUID(), partnerA, 1,
                new BigDecimal("100"), "Box", null, null, null, null);
        // priceChanged + currentPrice → effectivePrice = current
        CartItem withCurrent = snapshot.withValidation(false, null, true, new BigDecimal("80"));
        assertThat(withCurrent.effectivePrice()).isEqualByComparingTo("80");
        // без priceChanged → snapshot
        assertThat(snapshot.effectivePrice()).isEqualByComparingTo("100");
    }
}
