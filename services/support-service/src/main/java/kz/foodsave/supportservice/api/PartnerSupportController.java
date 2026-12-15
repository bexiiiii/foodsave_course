package kz.foodsave.supportservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.supportservice.api.dto.SupportDtos;
import kz.foodsave.supportservice.application.RefundService;
import kz.foodsave.supportservice.application.TicketService;
import kz.foodsave.supportservice.domain.Ticket;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@Tag(name = "Support (Partner)")
@PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER','PARTNER_STAFF')")
public class PartnerSupportController {

    private final TicketService ticketsSvc;
    private final RefundService refundsSvc;

    public PartnerSupportController(TicketService ticketsSvc, RefundService refundsSvc) {
        this.ticketsSvc = ticketsSvc;
        this.refundsSvc = refundsSvc;
    }

    @Operation(summary = "Партнёр: создать обращение в поддержку по заказу")
    @PostMapping("/api/v1/partner/orders/{orderId}/support")
    public ResponseEntity<SupportDtos.TicketResponse> createForOrder(
            @PathVariable UUID orderId,
            @Valid @RequestBody SupportDtos.CreateTicketRequest req) {
        UUID partnerId = currentPartnerId();
        // Партнёрское обращение: userId = инициатор (сотрудник), привязываем partner+order.
        Ticket t = ticketsSvc.create(currentUserId(), req.subject(),
                req.category() == null ? "GENERAL" : req.category(), req.reason(),
                orderId, partnerId, req.message());
        return ResponseEntity.ok(SupportDtos.TicketResponse.of(t, false));
    }

    @Operation(summary = "Партнёр: запросы на возврат по моему заведению")
    @GetMapping("/api/v1/partner/refund-requests")
    public Page<SupportDtos.RefundResponse> partnerRefunds(Pageable pageable) {
        Instant now = Instant.now();
        return refundsSvc.partnerList(currentPartnerId(), pageable)
                .map(r -> SupportDtos.RefundResponse.of(r, refundsSvc.slaBreached(r, now), false));
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject in token"));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("FORBIDDEN", "No partner context in token"));
    }
}
