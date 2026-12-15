package kz.foodsave.supportservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.supportservice.api.dto.SupportDtos;
import kz.foodsave.supportservice.application.MacroService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Шаблоны ответов поддержки. Основной путь — /api/v1/admin/support/macros;
 * алиас /api/v1/admin/tickets/macros работает через уже существующий маршрут
 * gateway (/api/v1/admin/tickets/**), пока для admin/support не добавлен свой.
 */
@RestController
@Tag(name = "Support (Admin) — macros")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminMacroController {

    private final MacroService macros;

    public AdminMacroController(MacroService macros) {
        this.macros = macros;
    }

    @Operation(summary = "Шаблоны ответов (переменные {имя}, {заказ}, {заведение}, {сумма}, {окно_выдачи})")
    @GetMapping({"/api/v1/admin/support/macros", "/api/v1/admin/tickets/macros"})
    public List<SupportDtos.MacroResponse> list() {
        return macros.list().stream().map(SupportDtos.MacroResponse::of).toList();
    }

    @Operation(summary = "Создать шаблон ответа")
    @PostMapping({"/api/v1/admin/support/macros", "/api/v1/admin/tickets/macros"})
    public SupportDtos.MacroResponse create(@Valid @RequestBody SupportDtos.MacroRequest req) {
        return SupportDtos.MacroResponse.of(
                macros.create(req.title(), req.body(), req.category(), currentAdminId(), role()));
    }

    @Operation(summary = "Изменить шаблон ответа")
    @PutMapping({"/api/v1/admin/support/macros/{id}", "/api/v1/admin/tickets/macros/{id}"})
    public SupportDtos.MacroResponse update(@PathVariable UUID id,
                                            @Valid @RequestBody SupportDtos.MacroRequest req) {
        return SupportDtos.MacroResponse.of(
                macros.update(id, req.title(), req.body(), req.category(), currentAdminId(), role()));
    }

    @Operation(summary = "Удалить шаблон ответа")
    @DeleteMapping({"/api/v1/admin/support/macros/{id}", "/api/v1/admin/tickets/macros/{id}"})
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        macros.delete(id, currentAdminId(), role());
        return ResponseEntity.noContent().build();
    }

    private static UUID currentAdminId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject in token"));
    }

    private static String role() {
        return SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN" : "ADMIN";
    }
}
