package kz.foodsave.cartservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.cartservice.api.dto.CartDtos;
import kz.foodsave.cartservice.application.GuestCartService;
import kz.foodsave.cartservice.application.GuestCartTokenService;
import kz.foodsave.cartservice.domain.Cart;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Анонимная корзина — без JWT. Клиент инициализирует, получает signed token,
 * передаёт его в каждом запросе через `X-Guest-Cart-Token`. После регистрации/
 * входа фронт вызывает /api/v1/cart/merge.
 */
@RestController
@RequestMapping("/api/v1/cart/guest")
@Tag(name = "Cart (guest)")
public class GuestCartController {

    private final GuestCartService guest;
    private final GuestCartTokenService tokens;

    public GuestCartController(GuestCartService guest, GuestCartTokenService tokens) {
        this.guest = guest;
        this.tokens = tokens;
    }

    @Operation(summary = "Создать анонимную корзину и выдать signed token (TTL 24h)")
    @PostMapping("/init")
    public ResponseEntity<CartDtos.GuestCartInitResponse> init() {
        UUID gid = guest.createEmpty();
        GuestCartTokenService.Issued t = tokens.issue(gid);
        return ResponseEntity.ok(new CartDtos.GuestCartInitResponse(gid, t.token(), t.expiresAt()));
    }

    @Operation(summary = "Получить анонимную корзину")
    @GetMapping
    public ResponseEntity<CartDtos.CartResponse> get(
            @RequestHeader("X-Guest-Cart-Token") String token) {
        UUID gid = tokens.verifyAndExtractCartId(token);
        Cart c = guest.get(gid);
        return ResponseEntity.ok(CartDtos.CartResponse.fromGuest(c, guest.ttlSeconds(gid)));
    }

    @Operation(summary = "Добавить позицию (guest)")
    @PostMapping("/items")
    public ResponseEntity<CartDtos.CartResponse> add(
            @RequestHeader("X-Guest-Cart-Token") String token,
            @Valid @RequestBody CartDtos.AddItemRequest req) {
        UUID gid = tokens.verifyAndExtractCartId(token);
        Cart c = guest.addItem(gid, req.boxId(), req.quantity());
        return ResponseEntity.ok(CartDtos.CartResponse.fromGuest(c, guest.ttlSeconds(gid)));
    }

    @Operation(summary = "Изменить количество (guest)")
    @PatchMapping("/items/{boxId}")
    public ResponseEntity<CartDtos.CartResponse> patch(
            @RequestHeader("X-Guest-Cart-Token") String token,
            @PathVariable UUID boxId,
            @Valid @RequestBody CartDtos.UpdateQuantityRequest req) {
        UUID gid = tokens.verifyAndExtractCartId(token);
        Cart c = guest.updateQuantity(gid, boxId, req.quantity());
        return ResponseEntity.ok(CartDtos.CartResponse.fromGuest(c, guest.ttlSeconds(gid)));
    }

    @Operation(summary = "Удалить позицию (guest)")
    @DeleteMapping("/items/{boxId}")
    public ResponseEntity<CartDtos.CartResponse> remove(
            @RequestHeader("X-Guest-Cart-Token") String token,
            @PathVariable UUID boxId) {
        UUID gid = tokens.verifyAndExtractCartId(token);
        Cart c = guest.removeItem(gid, boxId);
        return ResponseEntity.ok(CartDtos.CartResponse.fromGuest(c, guest.ttlSeconds(gid)));
    }
}
