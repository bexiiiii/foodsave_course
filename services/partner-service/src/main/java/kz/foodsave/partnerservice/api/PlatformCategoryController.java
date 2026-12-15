package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.partnerservice.application.PlatformCategoryService;
import kz.foodsave.partnerservice.domain.PlatformCategory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "Categories Management")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class PlatformCategoryController {

    private final PlatformCategoryService categories;

    public PlatformCategoryController(PlatformCategoryService categories) {
        this.categories = categories;
    }

    public record CategoryRequest(@NotBlank String nameRu, String nameKz, String nameEn, String iconUrl) {}
    public record ReorderRequest(List<UUID> orderedIds) {}

    @Operation(summary = "Список категорий по виду (ESTABLISHMENT/DISH/CUISINE)")
    @GetMapping("/api/v1/admin/categories/{kind}")
    public List<PlatformCategory> list(@PathVariable PlatformCategory.Kind kind,
                                       @RequestParam(defaultValue = "false") boolean onlyActive) {
        return categories.list(kind, onlyActive);
    }

    @Operation(summary = "Создать категорию")
    @PostMapping("/api/v1/admin/categories/{kind}")
    public PlatformCategory create(@PathVariable PlatformCategory.Kind kind,
                                   @Valid @RequestBody CategoryRequest req) {
        return categories.create(kind, req.nameRu(), req.nameKz(), req.nameEn(), req.iconUrl());
    }

    @Operation(summary = "Обновить категорию")
    @PutMapping("/api/v1/admin/categories/{id}")
    public PlatformCategory update(@PathVariable UUID id, @Valid @RequestBody CategoryRequest req) {
        return categories.update(id, req.nameRu(), req.nameKz(), req.nameEn(), req.iconUrl());
    }

    @Operation(summary = "Активность категории")
    @PatchMapping("/api/v1/admin/categories/{id}/active")
    public PlatformCategory setActive(@PathVariable UUID id, @RequestParam boolean active) {
        return categories.setActive(id, active);
    }

    @Operation(summary = "Отображать на главной (для ESTABLISHMENT)")
    @PatchMapping("/api/v1/admin/categories/{id}/on-home")
    public PlatformCategory setOnHome(@PathVariable UUID id, @RequestParam boolean onHome) {
        return categories.setOnHome(id, onHome);
    }

    @Operation(summary = "Переупорядочить категории")
    @PostMapping("/api/v1/admin/categories/reorder")
    public ResponseEntity<Void> reorder(@RequestBody ReorderRequest req) {
        categories.reorder(req.orderedIds());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Удалить категорию")
    @DeleteMapping("/api/v1/admin/categories/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        categories.delete(id);
        return ResponseEntity.noContent().build();
    }
}
