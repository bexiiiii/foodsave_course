package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.partnerservice.application.CuisineCategoryService;
import kz.foodsave.partnerservice.domain.CuisineCategory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Cuisine catalog")
public class CuisineCategoryController {

    private final CuisineCategoryService service;

    public CuisineCategoryController(CuisineCategoryService service) {
        this.service = service;
    }

    public record CategoryResponse(
            String slug,
            Map<String, String> name,
            String iconUrl,
            String parentSlug,
            int sortOrder,
            boolean hidden,
            @io.swagger.v3.oas.annotations.media.Schema(
                    description = "ESTABLISHMENT — вид заведения (фильтр по заведениям), DISH — категория блюда (фильтр по боксам)")
            String kind
    ) {
        public static CategoryResponse from(CuisineCategory c) {
            return new CategoryResponse(
                    c.getSlug(),
                    Map.of("ru", n(c.getName()), "kz", n(c.getNameKz()), "en", n(c.getNameEn())),
                    c.getIconUrl(),
                    c.getParentSlug(),
                    c.getSortOrder(),
                    c.isHidden(),
                    c.getKind());
        }
        private static String n(String s) { return s == null ? "" : s; }
    }

    public record CreateCategoryRequest(
            @NotBlank @Size(max = 100) String slug,
            @NotBlank @Size(max = 255) String nameRu,
            @Size(max = 255) String nameKz,
            @Size(max = 255) String nameEn,
            @Size(max = 500) String iconUrl,
            Integer sortOrder,
            @Size(max = 100) String parentSlug,
            @jakarta.validation.constraints.Pattern(regexp = "ESTABLISHMENT|DISH") String kind
    ) {}

    public record UpdateCategoryRequest(
            @Size(max = 255) String nameRu,
            @Size(max = 255) String nameKz,
            @Size(max = 255) String nameEn,
            @Size(max = 500) String iconUrl,
            Integer sortOrder,
            @Size(max = 100) String parentSlug,
            Boolean hidden
    ) {}

    // ── public ───────────────────────────────────────────────────────────

    @Operation(summary = "Справочник категорий (публичный)",
            description = """
                    Два разных справочника в одном списке, различаются полем kind:
                    - ESTABLISHMENT — вид заведения: пекарня, кафе, ресторан, супермаркет.
                      Назначается заведению, по нему фильтруется список заведений.
                    - DISH — категория блюда: выпечка, десерты, готовая еда, кофе.
                      Назначается боксу, по нему фильтруются боксы.

                    kind=ESTABLISHMENT или kind=DISH — только один из справочников.
                    Любой slug можно передать в /boxes/search?categories=… — бокс подходит,
                    если подходит его заведение или он сам.
                    """)
    @GetMapping("/catalog/categories")
    public ResponseEntity<List<CategoryResponse>> list(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String kind) {
        return ResponseEntity.ok(service.listPublic().stream()
                .filter(c -> kind == null || kind.isBlank() || c.getKind().equalsIgnoreCase(kind))
                .map(CategoryResponse::from).toList());
    }

    @Operation(summary = "Категория по slug")
    @GetMapping("/catalog/categories/{slug}")
    public ResponseEntity<CategoryResponse> get(@PathVariable String slug) {
        return ResponseEntity.ok(CategoryResponse.from(service.bySlug(slug)));
    }

    // ── admin ────────────────────────────────────────────────────────────

    @Operation(summary = "Полный справочник категорий (ADMIN)",
            description = "Включает скрытые категории, чтобы администратор видел тот же каталог, что и клиентское приложение, плюс снятые с витрины записи.")
    @GetMapping("/admin/catalog/categories")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<CategoryResponse>> listAdmin(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String kind) {
        return ResponseEntity.ok(service.listAll().stream()
                .filter(c -> kind == null || kind.isBlank() || c.getKind().equalsIgnoreCase(kind))
                .map(CategoryResponse::from).toList());
    }

    @Operation(summary = "Создать категорию (ADMIN)")
    @PostMapping("/admin/catalog/categories")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<CategoryResponse> create(@Valid @RequestBody CreateCategoryRequest req) {
        CuisineCategory c = service.create(req.slug(), req.nameRu(), req.nameKz(), req.nameEn(),
                req.iconUrl(), req.sortOrder(), req.parentSlug(), req.kind());
        return ResponseEntity.ok(CategoryResponse.from(c));
    }

    @Operation(summary = "Изменить категорию (ADMIN)")
    @PatchMapping("/admin/catalog/categories/{slug}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<CategoryResponse> update(@PathVariable String slug,
                                                   @Valid @RequestBody UpdateCategoryRequest req) {
        return ResponseEntity.ok(CategoryResponse.from(
                service.update(slug, req.nameRu(), req.nameKz(), req.nameEn(),
                        req.iconUrl(), req.sortOrder(), req.parentSlug(), req.hidden())));
    }

    @Operation(summary = "Скрыть категорию (ADMIN); permanent=true — удалить насовсем, если она нигде не используется")
    @DeleteMapping("/admin/catalog/categories/{slug}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable String slug,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean permanent) {
        // permanent=true — удалить насовсем (409, если категория используется); иначе — скрыть.
        if (permanent) service.hardDelete(slug);
        else service.softDelete(slug);
        return ResponseEntity.noContent().build();
    }
}
