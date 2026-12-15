package kz.foodsave.cartservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.cartservice.api.dto.CartDtos;
import kz.foodsave.cartservice.application.CartRateLimiter;
import kz.foodsave.cartservice.application.CartService;
import kz.foodsave.cartservice.application.CheckoutService;
import kz.foodsave.cartservice.application.GuestCartService;
import kz.foodsave.cartservice.application.GuestCartTokenService;
import kz.foodsave.cartservice.domain.Cart;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/cart")
@Tag(name = "Cart")
@PreAuthorize("isAuthenticated()")
public class CartController {

    private final CartService cart;
    private final CheckoutService checkout;
    private final GuestCartService guest;
    private final GuestCartTokenService tokens;

    public CartController(CartService cart, CheckoutService checkout,
                          GuestCartService guest, GuestCartTokenService tokens) {
        this.cart = cart;
        this.checkout = checkout;
        this.guest = guest;
        this.tokens = tokens;
    }

    @Operation(summary = "Get my cart (revalidates each item against box-service)")
    @GetMapping
    public ResponseEntity<CartDtos.CartResponse> get() {
        UUID userId = currentUserId();
        Cart c = cart.getOrEmpty(userId);
        return ResponseEntity.ok(CartDtos.CartResponse.from(c, cart.ttlSeconds(userId)));
    }

    @Operation(summary = "Add a box to cart")
    @PostMapping("/items")
    public ResponseEntity<CartDtos.CartResponse> add(@Valid @RequestBody CartDtos.AddItemRequest req) {
        UUID userId = currentUserId();
        Cart c = cart.addItem(userId, req.boxId(), req.quantity());
        return ResponseEntity.ok(CartDtos.CartResponse.from(c, cart.ttlSeconds(userId)));
    }

    @Operation(summary = "Update item quantity (0 — remove)")
    @PatchMapping("/items/{boxId}")
    public ResponseEntity<CartDtos.CartResponse> patch(@PathVariable UUID boxId,
                                                       @Valid @RequestBody CartDtos.UpdateQuantityRequest req) {
        UUID userId = currentUserId();
        Cart c = cart.updateQuantity(userId, boxId, req.quantity());
        return ResponseEntity.ok(CartDtos.CartResponse.from(c, cart.ttlSeconds(userId)));
    }

    @Operation(summary = "Remove a box from cart")
    @DeleteMapping("/items/{boxId}")
    public ResponseEntity<CartDtos.CartResponse> remove(@PathVariable UUID boxId) {
        UUID userId = currentUserId();
        Cart c = cart.removeItem(userId, boxId);
        return ResponseEntity.ok(CartDtos.CartResponse.from(c, cart.ttlSeconds(userId)));
    }

    public record FixResponse(CartDtos.CartResponse cart,
                              java.util.List<CartService.FixedItem> removed,
                              java.util.List<CartService.FixedItem> reduced,
                              /** Готовая строка для тоста: «Убрали 1 позицию, уменьшили 1». */
                              String message) {}

    @Operation(summary = "Исправить корзину: убрать недоступное, уменьшить до остатка",
            description = """
                    Когда в GET /cart есть hasUnavailable=true (blockers не пустой), оформить
                    заказ нельзя. Эта ручка приводит корзину в порядок одним нажатием:
                    - распроданные, снятые с продажи и с прошедшим окном выдачи — убираются (removed);
                    - где осталось меньше, чем в корзине, — количество уменьшается до остатка (reduced).
                    В ответе — исправленная корзина и что именно поменялось.
                    """)
    @PostMapping({"/fix", "/remove-unavailable"})
    public ResponseEntity<FixResponse> fix() {
        UUID userId = currentUserId();
        CartService.FixResult r = cart.fixUnavailable(userId);
        String message;
        if (r.removed().isEmpty() && r.reduced().isEmpty()) {
            message = "В корзине всё доступно";
        } else {
            StringBuilder m = new StringBuilder();
            if (!r.removed().isEmpty()) m.append("Убрали недоступное: ").append(r.removed().size());
            if (!r.reduced().isEmpty()) {
                if (!m.isEmpty()) m.append(". ");
                m.append("Уменьшили количество: ").append(r.reduced().size());
            }
            message = m.toString();
        }
        return ResponseEntity.ok(new FixResponse(
                CartDtos.CartResponse.from(r.cart(), cart.ttlSeconds(userId)), r.removed(), r.reduced(), message));
    }

    @Operation(summary = "Очистить корзину",
            description = """
                    Удаляет все позиции. Отвечает пустой корзиной (200) — экран можно
                    сразу перерисовать из ответа, без повторного GET /cart.
                    Пустую корзину очищать можно: ответ тот же.
                    Доступно двумя способами: DELETE /api/v1/cart и POST /api/v1/cart/clear.
                    """)
    @org.springframework.web.bind.annotation.RequestMapping(
            value = {"", "/clear"},
            method = {org.springframework.web.bind.annotation.RequestMethod.DELETE,
                      org.springframework.web.bind.annotation.RequestMethod.POST})
    public ResponseEntity<CartDtos.CartResponse> clear() {
        UUID userId = currentUserId();
        cart.clear(userId);
        return ResponseEntity.ok(CartDtos.CartResponse.from(Cart.empty(userId), 0));
    }

    @Operation(summary = "Merge guest cart into user cart after login/register. " +
            "Returns merged cart + list of boxIds dropped due to user-cart limits.")
    @PostMapping("/merge")
    public ResponseEntity<CartDtos.CartResponse> merge(
            @Valid @RequestBody CartDtos.MergeRequest req) {
        UUID userId = currentUserId();
        UUID gid = tokens.verifyAndExtractCartId(req.guestToken());
        GuestCartService.MergeResult res = guest.merge(userId, gid);
        // dropped boxIds — фронт показывает диалог. Возвращаем merged cart как обычный CartResponse.
        return ResponseEntity.ok(CartDtos.CartResponse.from(res.merged(), cart.ttlSeconds(userId)));
    }

    @Operation(
            summary = "Checkout — creates one Order per partner_id. Blocks if any item is unavailable.",
            tags = "Checkout"
    )
    @PostMapping("/checkout")
    public ResponseEntity<CartDtos.CheckoutResponse> checkout(
            @Parameter(description = "Idempotency-Key", required = true)
            @RequestHeader(value = "Idempotency-Key") String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Idempotency-Key header is required");
        }
        return ResponseEntity.ok(checkout.checkout(currentUserId(), idempotencyKey));
    }

    // ────────────────────────── error mapping ──────────────────────────

    @ExceptionHandler(CartRateLimiter.RateLimitExceededException.class)
    public ResponseEntity<Map<String, String>> onRateLimit(CartRateLimiter.RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("error", "RATE_LIMITED", "message", e.getMessage()));
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
