package kz.foodsave.advertisingservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.advertisingservice.application.AdvertisingService;
import kz.foodsave.advertisingservice.domain.Campaign;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "Advertising")
public class AdvertisingController {

    private final AdvertisingService ads;

    public AdvertisingController(AdvertisingService ads) {
        this.ads = ads;
    }

    public record CreateCampaignRequest(
            @NotBlank String name,
            @NotNull Campaign.Type type,
            String placement, String locale, UUID cityId,
            String title, String body, String imageUrl, String deepLink,
            Integer weight,
            BigDecimal geoLat, BigDecimal geoLng, Integer geoRadiusMeters,
            Integer frequencyCapPerWeek,
            Long budgetTotalCents,
            Integer costPerImpressionCents,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt
    ) {}

    public record CampaignResponse(
            UUID id, String name, Campaign.Type type, Campaign.Status status,
            String placement, String locale, String imageUrl, String deepLink,
            /** Заголовок и текст, которые рисует клиент. name — внутреннее имя кампании. */
            String title, String body,
            int frequencyCapPerWeek, Long budgetTotalCents, long spendCents,
            Instant startsAt, Instant endsAt
    ) {
        static CampaignResponse from(Campaign c) {
            return new CampaignResponse(c.getId(), c.getName(), c.getType(), c.getStatus(),
                    c.getPlacement(), c.getLocale(), c.getImageUrl(), c.getDeepLink(),
                    c.getTitle(), c.getBody(),
                    c.getFrequencyCapPerWeek(), c.getBudgetTotalCents(), c.getSpendCents(),
                    c.getStartsAt(), c.getEndsAt());
        }
    }

    public record TrackImpressionRequest(@NotNull UUID campaignId, String placement) {}

    // ────────────────────────── Admin ──────────────────────────

    @Operation(summary = "Admin: создать кампанию")
    @PostMapping("/api/v1/admin/ads/campaigns")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public ResponseEntity<CampaignResponse> create(@Valid @RequestBody CreateCampaignRequest req) {
        UUID admin = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        Campaign c = new Campaign(req.name(), req.type(), req.startsAt(), req.endsAt(), admin);
        c.setPlacement(req.placement());
        c.setLocale(req.locale());
        c.setCityId(req.cityId());
        c.setTitle(req.title()); c.setBody(req.body());
        c.setImageUrl(req.imageUrl()); c.setDeepLink(req.deepLink());
        if (req.weight() != null) c.setWeight(req.weight());
        c.setGeoLat(req.geoLat()); c.setGeoLng(req.geoLng()); c.setGeoRadiusMeters(req.geoRadiusMeters());
        if (req.frequencyCapPerWeek() != null) c.setFrequencyCapPerWeek(req.frequencyCapPerWeek());
        c.setBudgetTotalCents(req.budgetTotalCents());
        if (req.costPerImpressionCents() != null) c.setCostPerImpressionCents(req.costPerImpressionCents());
        return ResponseEntity.ok(CampaignResponse.from(ads.create(c)));
    }

    @Operation(summary = "Admin: список кампаний")
    @GetMapping("/api/v1/admin/ads/campaigns")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public ResponseEntity<List<CampaignResponse>> list() {
        return ResponseEntity.ok(ads.all().stream().map(CampaignResponse::from).toList());
    }

    @Operation(summary = "Admin: активировать кампанию")
    @PostMapping("/api/v1/admin/ads/campaigns/{id}/activate")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public ResponseEntity<CampaignResponse> activate(@PathVariable UUID id) {
        return ResponseEntity.ok(CampaignResponse.from(ads.activate(id)));
    }

    @Operation(summary = "Admin: остановить кампанию")
    @PostMapping("/api/v1/admin/ads/campaigns/{id}/pause")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public ResponseEntity<CampaignResponse> pause(@PathVariable UUID id) {
        return ResponseEntity.ok(CampaignResponse.from(ads.pause(id)));
    }

    @Operation(summary = "Admin: аналитика баннера/кампании (показы, расход, бюджет)")
    @GetMapping("/api/v1/admin/ads/campaigns/{id}/analytics")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
    public AdvertisingService.BannerAnalytics analytics(@PathVariable UUID id) {
        return ads.analytics(id);
    }

    // ────────────────────────── Public ──────────────────────────

    @Operation(
            summary = "Активные баннеры для экранов приложения",
            description = """
                    Возвращает баннеры, у которых сейчас идёт период показа, отсортированные по весу.
                    Доступно без авторизации: главный экран открывается и до входа.

                    Все три параметра необязательны. Если параметр не передан — по нему не фильтруем,
                    поэтому запрос без аргументов вернёт все активные баннеры.

                    Баннер пропадает из выдачи, когда исчерпан недельный лимит показов
                    (frequencyCapPerWeek) или бюджет кампании. Для авторизованного пользователя
                    лимит считается персонально, для гостя — только бюджет.

                    Показы отмечайте через POST /api/v1/ads/impressions, иначе лимиты не работают.
                    """)
    @GetMapping("/api/v1/ads/banners")
    public ResponseEntity<List<CampaignResponse>> banners(
            @io.swagger.v3.oas.annotations.Parameter(
                    description = "Место показа: HOME_TOP, HOME_MIDDLE, CATALOG_TOP, ORDER_SUCCESS, PROFILE. "
                            + "Без него придут баннеры всех мест сразу.",
                    example = "HOME_TOP")
            @RequestParam(required = false) String placement,
            @io.swagger.v3.oas.annotations.Parameter(
                    description = "Язык: ru, kz, en. Без него языковой фильтр не применяется.",
                    example = "ru")
            @RequestParam(required = false) String locale,
            @io.swagger.v3.oas.annotations.Parameter(description = "UUID города. Без него фильтр по городу не применяется.")
            @RequestParam(required = false) UUID city) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        return ResponseEntity.ok(ads.activeBanners(placement, locale, city, userId)
                .stream().map(CampaignResponse::from).toList());
    }

    @Operation(summary = "Трекинг показа баннера")
    @PostMapping("/api/v1/ads/impressions")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> trackImpression(@Valid @RequestBody TrackImpressionRequest req) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        ads.trackImpression(req.campaignId(), userId, req.placement());
        return ResponseEntity.noContent().build();
    }
}
