package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.boxservice.api.dto.TemplateScheduleDtos;
import kz.foodsave.boxservice.application.BoxMetricsService;
import kz.foodsave.boxservice.application.BoxPresenceService;
import kz.foodsave.boxservice.domain.BoxChangeHistoryRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/boxes")
@Tag(name = "Box Analytics")
public class BoxMetricsController {

    private final BoxMetricsService metrics;
    private final BoxChangeHistoryRepository history;
    private final BoxPresenceService presence;

    public BoxMetricsController(BoxMetricsService metrics, BoxChangeHistoryRepository history,
                                BoxPresenceService presence) {
        this.metrics = metrics;
        this.history = history;
        this.presence = presence;
    }

    @Operation(summary = "Зафиксировать показ бокса (views)")
    @PostMapping("/{id}/view")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<Void> view(@PathVariable UUID id) {
        metrics.recordView(id);
        return ResponseEntity.accepted().build();
    }

    @Operation(summary = "Зафиксировать открытие карточки бокса (clicks)")
    @PostMapping("/{id}/click")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<Void> click(@PathVariable UUID id) {
        metrics.recordClick(id);
        return ResponseEntity.accepted().build();
    }

    @Operation(summary = "Продлить live-присутствие на карточке бокса", description = "Уникальный пользователь считается 90 секунд после последнего heartbeat")
    @PostMapping("/{id}/presence")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<PresenceResponse> presence(@PathVariable UUID id) {
        String viewer = SecurityUtils.currentKeycloakId()
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No authenticated viewer"));
        return ResponseEntity.ok(new PresenceResponse(presence.heartbeat(id, viewer)));
    }

    public record PresenceResponse(long viewersNow) {}

    @Operation(summary = "Метрики бокса (views/clicks)")
    @GetMapping("/{id}/metrics")
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
    public TemplateScheduleDtos.MetricsResponse metrics(@PathVariable UUID id) {
        return TemplateScheduleDtos.MetricsResponse.from(metrics.get(currentPartnerId(), id));
    }

    @Operation(summary = "История изменений бокса (цена/кол-во/статус)")
    @GetMapping("/{id}/history")
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
    public Page<TemplateScheduleDtos.HistoryResponse> history(@PathVariable UUID id, Pageable pageable) {
        // Та же проверка владельца, что у метрик: раньше любой партнёр читал историю
        // чужого бокса (цены, остатки, id заказов).
        metrics.get(currentPartnerId(), id);
        return history.findByBoxIdOrderByChangedAtDesc(id, pageable)
                .map(TemplateScheduleDtos.HistoryResponse::from);
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
