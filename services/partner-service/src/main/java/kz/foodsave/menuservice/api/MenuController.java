package kz.foodsave.menuservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.menuservice.api.dto.MenuDtos;
import kz.foodsave.menuservice.application.CsvMenuImporter;
import kz.foodsave.menuservice.application.MenuService;
import kz.foodsave.menuservice.grpc.PosClient;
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
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/menu")
@Tag(name = "Menu")
public class MenuController {

    private final MenuService service;
    private final CsvMenuImporter csvImporter;
    private final PosClient posClient;
    private final kz.foodsave.menuservice.application.PosCategoryService categories;

    public MenuController(MenuService service, CsvMenuImporter csvImporter, PosClient posClient,
                          kz.foodsave.menuservice.application.PosCategoryService categories) {
        this.service = service;
        this.csvImporter = csvImporter;
        this.posClient = posClient;
        this.categories = categories;
    }

    @Operation(summary = "List menu items of current partner")
    @GetMapping("/items")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<MenuDtos.MenuItemResponse>> list() {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(MenuResponses.list(service.list(partnerId), categories, partnerId));
    }

    @Operation(summary = "Admin: меню конкретного заведения",
            description = "Карточке заведения в админке нужно то же меню, что видит само "
                    + "заведение: без него непонятно, из чего собирают боксы.")
    @GetMapping("/admin/items")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<MenuDtos.MenuItemResponse>> adminList(@RequestParam(required = false) UUID partnerId) {
        if (partnerId == null) {
            // Раздел «Меню» в админке: все позиции всех заведений одним списком.
            return ResponseEntity.ok(MenuResponses.listAll(service.listAll(), categories));
        }
        return ResponseEntity.ok(MenuResponses.list(service.list(partnerId), categories, partnerId));
    }

    @Operation(summary = "Admin: создать позицию в меню заведения",
            description = "Ручной ввод позиции, когда у заведения нет кассы или менеджер "
                    + "заводит меню за него.")
    @PostMapping("/admin/items")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<MenuDtos.MenuItemResponse> adminCreate(
            @RequestParam UUID partnerId, @Valid @RequestBody MenuDtos.CreateItemRequest req) {
        return ResponseEntity.ok(MenuDtos.MenuItemResponse.from(service.create(partnerId, req)));
    }

    @Operation(summary = "Admin: изменить позицию в меню заведения")
    @PutMapping("/admin/items/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<MenuDtos.MenuItemResponse> adminUpdate(
            @RequestParam UUID partnerId, @PathVariable UUID id,
            @Valid @RequestBody MenuDtos.UpdateItemRequest req) {
        return ResponseEntity.ok(MenuDtos.MenuItemResponse.from(service.update(partnerId, id, req)));
    }

    @Operation(summary = "Admin: удалить (архивировать) позицию в меню заведения")
    @DeleteMapping("/admin/items/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<Void> adminArchive(@RequestParam UUID partnerId, @PathVariable UUID id) {
        service.archive(partnerId, id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "List POS-synced categories of current partner")
    @GetMapping("/categories")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<MenuDtos.CategoryResponse>> categories() {
        return ResponseEntity.ok(categories.visibleByPartner(currentPartnerId())
                .stream().map(MenuDtos.CategoryResponse::from).toList());
    }

    @Operation(summary = "Create menu item")
    @PostMapping("/items")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<MenuDtos.MenuItemResponse> create(@Valid @RequestBody MenuDtos.CreateItemRequest req) {
        return ResponseEntity.ok(MenuDtos.MenuItemResponse.from(service.create(currentPartnerId(), req)));
    }

    @Operation(summary = "Update menu item (partial: null fields are kept)")
    @RequestMapping(value = "/items/{id}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<MenuDtos.MenuItemResponse> update(@PathVariable UUID id,
                                                            @Valid @RequestBody MenuDtos.UpdateItemRequest req) {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(MenuResponses.one(service.update(partnerId, id, req), categories, partnerId));
    }

    @Operation(summary = "Вернуть из кассы: снять ручные правки позиции")
    @PostMapping("/items/{id}/reset-overrides")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<MenuDtos.MenuItemResponse> resetOverrides(
            @PathVariable UUID id,
            @RequestBody(required = false) MenuDtos.ResetOverridesRequest req) {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(MenuResponses.one(
                service.resetOverrides(partnerId, id, req == null ? null : req.fields()), categories, partnerId));
    }

    @Operation(summary = "Archive (soft delete) menu item")
    @DeleteMapping("/items/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<Void> archive(@PathVariable UUID id) {
        service.archive(currentPartnerId(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Import menu from CSV")
    @PostMapping("/import/csv")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<MenuDtos.ImportSummary> importCsv(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new FoodSaveException("BAD_REQUEST", "File is empty");
        }
        try {
            return ResponseEntity.ok(csvImporter.importCsv(currentPartnerId(), file.getInputStream()));
        } catch (IOException e) {
            throw new FoodSaveException("IO_ERROR", "Cannot read uploaded file", e);
        }
    }

    @Operation(summary = "Trigger POS synchronization")
    @PostMapping("/pos/sync")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<MenuDtos.SyncResponse> syncPos() {
        return ResponseEntity.ok(posClient.syncMenu(currentPartnerId()));
    }

    @Operation(summary = "Admin: подтянуть меню из кассы заведения")
    @PostMapping("/admin/pos/sync")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<MenuDtos.SyncResponse> adminSyncPos(@RequestParam UUID partnerId) {
        return ResponseEntity.ok(posClient.syncMenu(partnerId));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId()
                .map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
