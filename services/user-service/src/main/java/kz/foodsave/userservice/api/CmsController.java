package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.application.CmsService;
import kz.foodsave.userservice.domain.CmsContent;
import kz.foodsave.userservice.domain.CmsContentHistory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "CMS Content")
public class CmsController {

    private final CmsService cms;

    public CmsController(CmsService cms) {
        this.cms = cms;
    }

    /**
     * @param expectedVersion необязательно: версия, открытая в редакторе админки.
     *                        Не совпала с текущей — 409 CMS_VERSION_CONFLICT.
     */
    public record UpsertRequest(@NotBlank @Size(max = 48) String key, String locale, @Size(max = 255) String title,
                                @NotBlank String body, Integer expectedVersion) {}

    /** Документ для админки: тот же контент плюс «кто опубликовал». */
    public record AdminContentRow(UUID id, String key, String locale, String title, String body, int version,
                                  Instant updatedAt, UUID updatedBy, String updatedByName) {
        static AdminContentRow of(CmsContent c) {
            return new AdminContentRow(c.getId(), c.getContentKey(), c.getLocale(), c.getTitle(), c.getBody(),
                    c.getVersion(), c.getUpdatedAt(), c.getUpdatedBy(), c.getUpdatedByName());
        }
    }

    public record AdminContentList(List<CmsService.LegalDoc> legalDocs, List<AdminContentRow> items) {}

    public record HistoryRow(UUID id, int version, String title, String body, Instant publishedAt,
                             UUID updatedBy, String updatedByName) {
        static HistoryRow of(CmsContentHistory h) {
            return new HistoryRow(h.getId(), h.getVersion(), h.getTitle(), h.getBody(), h.getPublishedAt(),
                    h.getUpdatedBy(), h.getUpdatedByName());
        }
    }

    @Operation(summary = "Публичный контент (privacy/terms/help/faq)")
    @GetMapping("/api/v1/public/content/{key}")
    public CmsContent get(@PathVariable String key, @RequestParam(required = false) String locale) {
        return cms.get(key, locale);
    }

    @Operation(summary = "Admin: создать/обновить контент",
            description = "Каждая публикация сохраняется в истории редакций. expectedVersion — защита от "
                    + "одновременной правки (409, если документ уже обновили).")
    @PutMapping("/api/v1/admin/content")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public CmsContent upsert(@Valid @RequestBody UpsertRequest req) {
        UUID by = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String name = SecurityUtils.currentJwt().map(CmsController::nameOf).orElse(null);
        return cms.upsert(req.key().trim(), req.locale(), req.title(), req.body(), by, name, req.expectedVersion());
    }

    /*
     * Админские GET висят на том же /api/v1/admin/content: шлюз пропускает в
     * user-service только этот путь (без /**), а различаются они параметрами.
     */

    @Operation(summary = "Admin: все документы CMS и список юридических страниц",
            description = "legalDocs — документы, которые открываются по /legal/{slug}; items — все строки CMS "
                    + "с версией и автором публикации.")
    @GetMapping(value = "/api/v1/admin/content", params = "!history")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public AdminContentList list() {
        return new AdminContentList(CmsService.LEGAL_DOCS, cms.all().stream().map(AdminContentRow::of).toList());
    }

    @Operation(summary = "Admin: история редакций документа",
            description = "GET /api/v1/admin/content?history&key=privacy-policy&locale=ru — новые сверху.")
    @GetMapping(value = "/api/v1/admin/content", params = "history")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public List<HistoryRow> history(@RequestParam String key, @RequestParam(required = false) String locale) {
        return cms.history(key, locale).stream().map(HistoryRow::of).toList();
    }

    private static String nameOf(Jwt jwt) {
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String email = jwt.getClaimAsString("email");
        if (email != null && !email.isBlank()) return email;
        return jwt.getClaimAsString("preferred_username");
    }
}
