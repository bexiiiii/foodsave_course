package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.orderservice.api.dto.OrderDtos;
import kz.foodsave.orderservice.application.OrderService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Выдача заказа в заведении партнёра через FoodSave Pro.
 * Поток: scan QR (или scan-code fallback) → показать заказ → confirm → COMPLETED.
 */
@RestController
@RequestMapping("/api/v1/partner/pickup")
@Tag(name = "Pickup", description = "Выдача заказа (FoodSave Pro)")
public class PickupController {

    private final OrderService orders;

    public PickupController(OrderService orders) {
        this.orders = orders;
    }

    @Operation(summary = "Скан QR-кода клиента — показать заказ (статус не меняется)")
    @PostMapping("/scan")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.PickupOrderResponse> scan(
            @Valid @RequestBody OrderDtos.ScanPickupRequest req) {
        return ResponseEntity.ok(orders.scanPickup(currentPartnerId(), req.token()));
    }

    @Operation(summary = "Fallback: ввод order_code вручную — показать заказ")
    @PostMapping("/scan-code")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.PickupOrderResponse> scanByCode(
            @Valid @RequestBody OrderDtos.ScanPickupByCodeRequest req) {
        return ResponseEntity.ok(orders.scanPickupByCode(currentPartnerId(), req.code()));
    }

    @Operation(summary = "Подтвердить выдачу — заказ COMPLETED")
    @PostMapping("/confirm")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<OrderDtos.OrderResponse> confirm(
            @Valid @RequestBody OrderDtos.ConfirmPickupRequest req) {
        return ResponseEntity.ok(
                OrderDtos.OrderResponse.from(orders.confirmPickup(currentPartnerId(), req.orderId())));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
