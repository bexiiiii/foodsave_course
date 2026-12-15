package kz.foodsave.menuservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import kz.foodsave.menuservice.api.dto.MenuDtos;
import kz.foodsave.menuservice.application.MenuService;
import kz.foodsave.menuservice.application.PosCategoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Меню заведения из админки — те же операции, что у партнёра в /api/v1/menu/items,
 * но для любого заведения. Маршрут в шлюзе объявлен раньше partner-service.
 */
@RestController
@RequestMapping("/api/v1/admin/partners/{partnerId}/menu")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Admin menu")
public class AdminPartnerMenuController {

    private final MenuService service;
    private final PosCategoryService categories;

    public AdminPartnerMenuController(MenuService service, PosCategoryService categories) {
        this.service = service;
        this.categories = categories;
    }

    @Operation(summary = "Admin: позиции меню заведения")
    @GetMapping("/items")
    public ResponseEntity<List<MenuDtos.MenuItemResponse>> list(@PathVariable UUID partnerId,
                                                                @RequestParam(defaultValue = "false") boolean includeDeleted) {
        return ResponseEntity.ok(MenuResponses.list(
                includeDeleted ? service.listWithDeleted(partnerId) : service.list(partnerId), categories, partnerId));
    }

    @Operation(summary = "Admin: категории меню из кассы")
    @GetMapping("/categories")
    public ResponseEntity<List<MenuDtos.CategoryResponse>> categories(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(categories.visibleByPartner(partnerId)
                .stream().map(MenuDtos.CategoryResponse::from).toList());
    }

    @Operation(summary = "Admin: добавить позицию")
    @PostMapping("/items")
    public ResponseEntity<MenuDtos.MenuItemResponse> create(@PathVariable UUID partnerId,
                                                            @Valid @RequestBody MenuDtos.CreateItemRequest req) {
        return ResponseEntity.ok(MenuResponses.one(service.create(partnerId, req), categories, partnerId));
    }

    @Operation(summary = "Admin: изменить позицию (частично)")
    @RequestMapping(value = "/items/{id}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public ResponseEntity<MenuDtos.MenuItemResponse> update(@PathVariable UUID partnerId, @PathVariable UUID id,
                                                            @Valid @RequestBody MenuDtos.UpdateItemRequest req) {
        return ResponseEntity.ok(MenuResponses.one(service.update(partnerId, id, req), categories, partnerId));
    }

    @Operation(summary = "Admin: вернуть поля позиции из кассы")
    @PostMapping("/items/{id}/reset-overrides")
    public ResponseEntity<MenuDtos.MenuItemResponse> resetOverrides(
            @PathVariable UUID partnerId, @PathVariable UUID id,
            @RequestBody(required = false) MenuDtos.ResetOverridesRequest req) {
        return ResponseEntity.ok(MenuResponses.one(
                service.resetOverrides(partnerId, id, req == null ? null : req.fields()), categories, partnerId));
    }

    @Operation(summary = "Admin: удалить позицию (мягко: строка остаётся с причиной)")
    @DeleteMapping("/items/{id}")
    public ResponseEntity<Void> archive(@PathVariable UUID partnerId, @PathVariable UUID id,
                                        @RequestParam(required = false) @Size(max = 500) String reason) {
        service.archive(partnerId, id, reason);
        return ResponseEntity.noContent().build();
    }
}
