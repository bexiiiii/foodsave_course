package kz.foodsave.advertisingservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.advertisingservice.application.StoryService;
import kz.foodsave.advertisingservice.domain.Story;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Промо-сторис (Instagram-style) для главного экрана.
 *  - Платформенные (admin) — сразу ACTIVE
 *  - Партнёрские (owner) — PENDING_MODERATION → admin approve/reject
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Stories")
public class StoryController {

    private final StoryService stories;

    public StoryController(StoryService stories) {
        this.stories = stories;
    }

    public record CreateStoryRequest(
            @NotBlank String title,
            String subtitle,
            @NotBlank String mediaUrl,
            Story.MediaType mediaType,
            String ctaText,
            String deepLink,
            String locale,
            UUID cityId,
            Integer sortOrder,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt
    ) {}

    /**
     * Пустая строка в текстовом поле очищает его; {@code clearCity=true}
     * делает сторис общей для всех городов.
     */
    public record EditStoryRequest(String title, String subtitle, String mediaUrl, String ctaText,
                                   String deepLink, UUID cityId, Instant startsAt, Instant endsAt,
                                   Integer sortOrder, Boolean clearCity, String locale) {}

    public record RejectRequest(@NotBlank String note) {}

    /**
     * Что делать по нажатию на кнопку сторис — уже разобранное из deepLink,
     * чтобы приложению не парсить строку самому.
     *
     * <p>type: BOX → открыть бокс targetId; PARTNER → карточку заведения;
     * CATEGORY → ленту с фильтром categories=targetId; URL → открыть url
     * в браузере; NONE — кнопки нет.</p>
     */
    public record StoryAction(String type, String targetId, String url, String deepLink) {
        static StoryAction of(String deepLink, UUID partnerId) {
            if (deepLink == null || deepLink.isBlank()) {
                return partnerId == null ? new StoryAction("NONE", null, null, null)
                        : new StoryAction("PARTNER", partnerId.toString(), null, "foodsave://partner/" + partnerId);
            }
            String link = deepLink.trim();
            if (link.startsWith("http://") || link.startsWith("https://")) {
                return new StoryAction("URL", null, link, null);
            }
            String rest = link.replaceFirst("^foodsave://", "");
            String[] parts = rest.split("[/?]", 3);
            String kind = parts[0].toLowerCase();
            String id = parts.length > 1 ? parts[1] : null;
            return switch (kind) {
                case "box", "boxes" -> new StoryAction("BOX", id, null, link);
                case "partner", "partners", "venue" -> new StoryAction("PARTNER", id, null, link);
                case "category", "categories" -> new StoryAction("CATEGORY", id, null, link);
                default -> new StoryAction("DEEPLINK", id, null, link);
            };
        }
    }

    public record StoryResponse(
            UUID id, UUID partnerId, String title, String subtitle,
            String mediaUrl, Story.MediaType mediaType, String ctaText, String deepLink,
            Story.Status status, long viewCount, long clickCount,
            Instant startsAt, Instant endsAt,
            StoryAction action
    ) {
        static StoryResponse from(Story s) {
            return new StoryResponse(s.getId(), s.getPartnerId(), s.getTitle(), s.getSubtitle(),
                    s.getMediaUrl(), s.getMediaType(), s.getCtaText(), s.getDeepLink(),
                    s.getStatus(), s.getViewCount(), s.getClickCount(),
                    s.getStartsAt(), s.getEndsAt(),
                    StoryAction.of(s.getDeepLink(), s.getPartnerId()));
        }
    }

    /** Админская карточка: всё из публичной плюс таргетинг и модерация. */
    public record AdminStoryResponse(
            UUID id, UUID partnerId, String title, String subtitle,
            String mediaUrl, Story.MediaType mediaType, String ctaText, String deepLink,
            Story.Status status, long viewCount, long clickCount,
            Instant startsAt, Instant endsAt,
            StoryAction action,
            UUID cityId, int sortOrder, String locale, String moderationNote, Instant createdAt
    ) {
        static AdminStoryResponse from(Story s) {
            return new AdminStoryResponse(s.getId(), s.getPartnerId(), s.getTitle(), s.getSubtitle(),
                    s.getMediaUrl(), s.getMediaType(), s.getCtaText(), s.getDeepLink(),
                    s.getStatus(), s.getViewCount(), s.getClickCount(),
                    s.getStartsAt(), s.getEndsAt(),
                    StoryAction.of(s.getDeepLink(), s.getPartnerId()),
                    s.getCityId(), s.getSortOrder(), s.getLocale(), s.getModerationNote(),
                    s.getCreatedAt());
        }
    }

    // ───────────────────── Public feed ─────────────────────

    @Operation(
            summary = "Лента сторис на главном экране",
            description = """
                    Сторис в порядке sortOrder. Доступно без авторизации.

                    В выдачу попадают только сторис со статусом ACTIVE, у которых текущий момент
                    внутри окна startsAt..endsAt. Статуса PUBLISHED в сервисе нет — сохранённая
                    с ним сторис не появится нигде.

                    locale и city необязательны: если не переданы, по ним не фильтруем.
                    Просмотры и нажатия отмечайте через /stories/{id}/view и /stories/{id}/click.

                    Кнопка сторис (ctaText) ведёт по action: type=BOX — открыть бокс targetId,
                    PARTNER — карточку заведения, CATEGORY — ленту с фильтром, URL — браузер.
                    Боксы закрытых сейчас заведений открываются: GET /boxes/{id} их больше не прячет.
                    """)
    @GetMapping("/stories")
    public ResponseEntity<List<StoryResponse>> feed(@RequestParam(required = false) String locale,
                                                    @RequestParam(required = false) UUID city) {
        return ResponseEntity.ok(stories.feed(locale, city)
                .stream().map(StoryResponse::from).toList());
    }

    @Operation(summary = "Track story view")
    @PostMapping("/stories/{id}/view")
    public ResponseEntity<Void> trackView(@PathVariable UUID id) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        stories.trackView(id, userId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Track story click (CTA tap)")
    @PostMapping("/stories/{id}/click")
    public ResponseEntity<Void> trackClick(@PathVariable UUID id) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        stories.trackClick(id, userId);
        return ResponseEntity.noContent().build();
    }

    // ───────────────────── Partner (own promo stories) ─────────────────────

    @Operation(summary = "Partner: create promo story (goes to moderation)")
    @PostMapping("/partners/me/stories")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<StoryResponse> createPartnerStory(@Valid @RequestBody CreateStoryRequest req) {
        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id"));
        UUID createdBy = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElseThrow();
        Story s = stories.create(partnerId, req.title(), req.mediaUrl(), req.mediaType(),
                req.startsAt(), req.endsAt(), createdBy, req.subtitle(), req.ctaText(),
                req.deepLink(), req.locale(), req.cityId(), req.sortOrder());
        return ResponseEntity.ok(StoryResponse.from(s));
    }

    @Operation(summary = "Partner: my stories")
    @GetMapping("/partners/me/stories")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<List<StoryResponse>> myStories() {
        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id"));
        return ResponseEntity.ok(stories.byPartner(partnerId)
                .stream().map(StoryResponse::from).toList());
    }

    // ───────────────────── Admin ─────────────────────

    @Operation(summary = "Admin: create platform story (instantly ACTIVE)")
    @PostMapping("/admin/stories")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<AdminStoryResponse> createPlatformStory(@Valid @RequestBody CreateStoryRequest req) {
        UUID createdBy = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElseThrow();
        Story s = stories.create(null, req.title(), req.mediaUrl(), req.mediaType(),
                req.startsAt(), req.endsAt(), createdBy, req.subtitle(), req.ctaText(),
                req.deepLink(), req.locale(), req.cityId(), req.sortOrder());
        return ResponseEntity.ok(AdminStoryResponse.from(stories.activate(s.getId())));
    }

    @Operation(summary = "Admin: stories pending moderation")
    @GetMapping("/admin/stories/pending")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<List<AdminStoryResponse>> pending() {
        return ResponseEntity.ok(stories.pendingModeration()
                .stream().map(AdminStoryResponse::from).toList());
    }

    @Operation(summary = "Admin: all stories")
    @GetMapping("/admin/stories")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<List<AdminStoryResponse>> all() {
        return ResponseEntity.ok(stories.listForAdmin().stream().map(AdminStoryResponse::from).toList());
    }

    @Operation(summary = "Admin: edit story")
    @PatchMapping("/admin/stories/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<AdminStoryResponse> edit(@PathVariable UUID id,
                                              @Valid @RequestBody EditStoryRequest req) {
        return ResponseEntity.ok(AdminStoryResponse.from(
                stories.edit(id, req.title(), req.subtitle(), req.mediaUrl(), req.ctaText(),
                        req.deepLink(), req.cityId(), Boolean.TRUE.equals(req.clearCity()),
                        req.startsAt(), req.endsAt(), req.sortOrder(), req.locale())));
    }

    @Operation(summary = "Admin: activate story (approve)")
    @PostMapping("/admin/stories/{id}/activate")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<AdminStoryResponse> activate(@PathVariable UUID id) {
        return ResponseEntity.ok(AdminStoryResponse.from(stories.activate(id)));
    }

    @Operation(summary = "Admin: pause story")
    @PostMapping("/admin/stories/{id}/pause")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<AdminStoryResponse> pause(@PathVariable UUID id) {
        return ResponseEntity.ok(AdminStoryResponse.from(stories.pause(id)));
    }

    @Operation(summary = "Admin: reject partner story")
    @PostMapping("/admin/stories/{id}/reject")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<AdminStoryResponse> reject(@PathVariable UUID id,
                                                @Valid @RequestBody RejectRequest req) {
        return ResponseEntity.ok(AdminStoryResponse.from(stories.reject(id, req.note())));
    }
}
