package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.paymentservice.application.SavedCardService;
import kz.foodsave.paymentservice.domain.SavedCard;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Управление банковскими картами покупателя.
 *
 * Привязка: после успешной card-bind транзакции Paylink возвращает
 * {@code credit_card.token} + маскированные метаданные — фронт передаёт их сюда.
 * PAN/CVV на нашей стороне не хранятся (PCI DSS).
 */
@RestController
@RequestMapping({"/api/v1/me/cards", "/api/v1/me/payment-methods"})
@Tag(name = "Payment", description = "Customer payment methods and saved cards")
@PreAuthorize("isAuthenticated()")
public class SavedCardController {

    private final SavedCardService cards;

    public SavedCardController(SavedCardService cards) {
        this.cards = cards;
    }

    public record UpdateCardRequest(Short expMonth, Short expYear, String holder) {}

    public record CardResponse(
            UUID id, String brand, String last4, Short expMonth, Short expYear,
            String holder, boolean isDefault
    ) {
        static CardResponse from(SavedCard c) {
            return new CardResponse(c.getId(), c.getBrand(), c.getLast4(),
                    c.getExpMonth(), c.getExpYear(), c.getHolder(), c.isDefault());
        }
    }

    @Operation(summary = "List my saved cards (default first)")
    @GetMapping
    public ResponseEntity<List<CardResponse>> list() {
        return ResponseEntity.ok(cards.list(currentUserId())
                .stream().map(CardResponse::from).toList());
    }

    // Ручки «сохранить карту» здесь нет намеренно. Токен выдаёт провайдер
    // вместе с успешной оплатой, и принимать его от клиента нельзя: любой
    // авторизованный пользователь мог бы прислать чужой токен и получить
    // возможность платить чужой картой. Карта появляется в списке сама,
    // если заказ оплачивали с флагом saveCard.

    @Operation(summary = "Update card metadata (expiry / holder). PAN cannot be changed.")
    @PatchMapping("/{id}")
    public ResponseEntity<CardResponse> update(@PathVariable UUID id,
                                               @Valid @RequestBody UpdateCardRequest req) {
        return ResponseEntity.ok(CardResponse.from(
                cards.updateMeta(currentUserId(), id, req.expMonth(), req.expYear(), req.holder())));
    }

    @Operation(summary = "Set card as default for checkout")
    @PutMapping("/{id}/default")
    public ResponseEntity<CardResponse> setDefault(@PathVariable UUID id) {
        return ResponseEntity.ok(CardResponse.from(cards.setDefault(currentUserId(), id)));
    }

    @Operation(summary = "Delete (deactivate) a saved card")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        cards.delete(currentUserId(), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
