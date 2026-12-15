package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.api.dto.TemplateScheduleDtos;
import kz.foodsave.boxservice.application.BoxTemplateService;
import kz.foodsave.boxservice.application.PlatformSettingsService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/box-templates")
@Tag(name = "Box Templates")
@PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
public class BoxTemplateController {

    private final BoxTemplateService templates;
    private final PlatformSettingsService settings;

    public BoxTemplateController(BoxTemplateService templates, PlatformSettingsService settings) {
        this.templates = templates;
        this.settings = settings;
    }

    @Operation(summary = "Список шаблонов боксов")
    @GetMapping
    public List<TemplateScheduleDtos.TemplateResponse> list(
            @RequestParam(defaultValue = "false") boolean includeArchived) {
        return templates.list(currentPartnerId(), includeArchived).stream()
                .map(TemplateScheduleDtos.TemplateResponse::from).toList();
    }

    @Operation(summary = "Создать шаблон")
    @PostMapping
    public ResponseEntity<TemplateScheduleDtos.TemplateResponse> create(
            @Valid @RequestBody TemplateScheduleDtos.CreateTemplateRequest req) {
        var t = templates.create(currentPartnerId(), req.name(), req.category(), req.description(),
                req.imageUrl(), req.pickupRules(), req.defaultPrice(), req.defaultDiscountPercent(),
                req.defaultQuantity(),
                // Своя длительность не указана — окно выдачи по умолчанию из настроек платформы.
                req.defaultPickupDurationMinutes() == null
                        ? settings.defaultPickupDurationMinutes() : req.defaultPickupDurationMinutes());
        if (req.items() != null) templates.setItems(currentPartnerId(), t.getId(), req.items());
        return ResponseEntity.ok(TemplateScheduleDtos.TemplateResponse.from(t));
    }

    @Operation(summary = "Шаблон по id")
    @GetMapping("/{id}")
    public TemplateScheduleDtos.TemplateResponse get(@PathVariable UUID id) {
        return TemplateScheduleDtos.TemplateResponse.from(templates.get(currentPartnerId(), id));
    }

    @Operation(summary = "Обновить шаблон")
    @PutMapping("/{id}")
    public TemplateScheduleDtos.TemplateResponse update(
            @PathVariable UUID id, @Valid @RequestBody TemplateScheduleDtos.UpdateTemplateRequest req) {
        var t = templates.update(currentPartnerId(), id, req.name(), req.category(), req.description(),
                req.imageUrl(), req.pickupRules(), req.defaultPrice(), req.defaultDiscountPercent(),
                req.defaultQuantity(), req.defaultPickupDurationMinutes());
        if (req.items() != null) t.setItems(req.items());
        return TemplateScheduleDtos.TemplateResponse.from(t);
    }

    @Operation(summary = "Дублировать шаблон")
    @PostMapping("/{id}/duplicate")
    public TemplateScheduleDtos.TemplateResponse duplicate(@PathVariable UUID id) {
        return TemplateScheduleDtos.TemplateResponse.from(templates.duplicate(currentPartnerId(), id));
    }

    @Operation(summary = "Архивировать шаблон")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> archive(@PathVariable UUID id) {
        templates.archive(currentPartnerId(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Создать бокс на основе шаблона")
    @PostMapping("/{id}/create-box")
    public ResponseEntity<BoxDtos.BoxResponse> createBox(
            @PathVariable UUID id, @Valid @RequestBody TemplateScheduleDtos.CreateBoxFromTemplateRequest req) {
        var box = templates.createBox(currentPartnerId(), id, req.title(), req.price(),
                req.quantity(), req.pickupWindowStart(), req.pickupWindowEnd());
        return ResponseEntity.ok(BoxDtos.BoxResponse.from(box));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
