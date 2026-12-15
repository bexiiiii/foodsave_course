package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.AnalyticsService;
import kz.foodsave.analyticsservice.application.AnalyticsWindow;
import kz.foodsave.analyticsservice.application.PartnerOverviewService;
import kz.foodsave.analyticsservice.domain.PartnerOverview;
import kz.foodsave.analyticsservice.domain.HourBucket;
import kz.foodsave.analyticsservice.domain.HourCount;
import kz.foodsave.analyticsservice.domain.PartnerStats;
import kz.foodsave.analyticsservice.domain.PlatformStats;
import kz.foodsave.analyticsservice.domain.TopBox;
import kz.foodsave.analyticsservice.domain.TopPartner;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "Analytics")
public class AnalyticsController {

    private final AnalyticsService analytics;
    private final PartnerOverviewService overview;

    public AnalyticsController(AnalyticsService analytics, PartnerOverviewService overview) {
        this.analytics = analytics;
        this.overview = overview;
    }

    @Operation(summary = "Admin: общая dashboard платформы")
    @GetMapping("/api/v1/admin/analytics/dashboard")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<PlatformStats> dashboard(@RequestParam(defaultValue = "30d") String period,
                                                   @RequestParam(required = false) String from,
                                                   @RequestParam(required = false) String to) {
        return ResponseEntity.ok(analytics.platformStats(AnalyticsWindow.resolve(from, to, period)));
    }

    @Operation(summary = "Admin: заказы и выручка платформы по дням (график главной)")
    @GetMapping("/api/v1/admin/analytics/daily")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<kz.foodsave.analyticsservice.domain.DayPoint>> adminDaily(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(defaultValue = "Asia/Almaty") String tz,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        java.time.ZoneId zone;
        try {
            zone = java.time.ZoneId.of(tz);
        } catch (Exception e) {
            zone = java.time.ZoneId.of("Asia/Almaty");
        }
        // from/to — дни Алматы включительно: по точке на каждый день, перекрывают period.
        return ResponseEntity.ok(analytics.partnerDaily(null, AnalyticsWindow.resolve(from, to, period), zone));
    }

    @Operation(summary = "Admin: аналитика по партнёру")
    @GetMapping("/api/v1/admin/analytics/partners/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<PartnerStats> adminPartner(@PathVariable UUID id,
                                                     @RequestParam(defaultValue = "30d") String period,
                                                     @RequestParam(required = false) String from,
                                                     @RequestParam(required = false) String to) {
        return ResponseEntity.ok(analytics.partnerStats(id, AnalyticsWindow.resolve(from, to, period)));
    }

    @Operation(summary = "Партнёр: своя аналитика")
    @GetMapping("/api/v1/partners/me/analytics")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<PartnerStats> myStats(@RequestParam(defaultValue = "30d") String period) {
        return ResponseEntity.ok(analytics.partnerStats(currentPartnerId(), period));
    }

    @Operation(summary = "Партнёр: заказы и выручка по дням (график)")
    @GetMapping("/api/v1/partners/me/analytics/daily")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<kz.foodsave.analyticsservice.domain.DayPoint>> myDaily(
            @RequestParam(defaultValue = "30d") String period,
            @RequestParam(defaultValue = "Asia/Almaty") String tz) {
        java.time.ZoneId zone;
        try {
            zone = java.time.ZoneId.of(tz);
        } catch (Exception e) {
            zone = java.time.ZoneId.of("Asia/Almaty");
        }
        var series = analytics.partnerDaily(currentPartnerId(), period, zone);
        // Деньги заведения видит владелец, сотруднику на выдаче — только счётчик заказов.
        if (staffOnly()) {
            series = series.stream().map(kz.foodsave.analyticsservice.domain.DayPoint::withoutMoney).toList();
        }
        return ResponseEntity.ok(series);
    }

    @Operation(summary = "Партнёр: сводка экрана «Аналитика» с предыдущим периодом",
            description = """
                    Окно — последние N календарных дней по period (7d/30d/90d), включая сегодня,
                    или from/to (YYYY-MM-DD включительно, до 366 дней). previous — окно той же
                    длины прямо перед ним. Дни и часы — в зоне tz. Сотруднику без доступа к
                    деньгам gmv приходит null.
                    """)
    @GetMapping("/api/v1/partners/me/analytics/overview")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<PartnerOverview> myOverview(@RequestParam(defaultValue = "30d") String period,
                                                      @RequestParam(required = false) String from,
                                                      @RequestParam(required = false) String to,
                                                      @RequestParam(defaultValue = "Asia/Almaty") String tz) {
        java.time.ZoneId zone;
        try {
            zone = java.time.ZoneId.of(tz);
        } catch (Exception e) {
            zone = AnalyticsWindow.KZ;
        }
        return ResponseEntity.ok(overview.overview(currentPartnerId(),
                overview.window(from, to, period), zone, !staffOnly()));
    }

    private static boolean staffOnly() {
        return SecurityUtils.hasRole("PARTNER_STAFF") && !SecurityUtils.hasRole("PARTNER")
                && !SecurityUtils.hasRole("PARTNER_OWNER") && !SecurityUtils.hasRole("PARTNER_MANAGER");
    }

    // ────────────────────────── глубокая аналитика ──────────────────────────

    @Operation(summary = "Топ-боксы по продажам (по партнёру или глобально)")
    @GetMapping("/api/v1/admin/analytics/top-boxes")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<TopBox>> adminTopBoxes(@RequestParam(required = false) UUID partnerId,
                                                       @RequestParam(defaultValue = "30d") String period,
                                                       @RequestParam(defaultValue = "20") int limit,
                                                       @RequestParam(required = false) String from,
                                                       @RequestParam(required = false) String to) {
        return ResponseEntity.ok(analytics.topBoxes(partnerId, AnalyticsWindow.resolve(from, to, period), limit));
    }

    @Operation(summary = "Партнёр: свои топ-продаваемые боксы")
    @GetMapping("/api/v1/partners/me/analytics/top-boxes")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<TopBox>> myTopBoxes(@RequestParam(defaultValue = "30d") String period,
                                                    @RequestParam(defaultValue = "20") int limit,
                                                    @RequestParam(required = false) String from,
                                                    @RequestParam(required = false) String to) {
        // from/to — то же календарное окно, что у /overview; без них — как раньше, скользящее.
        return ResponseEntity.ok(analytics.topBoxes(currentPartnerId(), AnalyticsWindow.resolve(from, to, period), limit));
    }

    @Operation(summary = "Топ-партнёры платформы (orderBy=gmv|orders)")
    @GetMapping("/api/v1/admin/analytics/top-partners")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<TopPartner>> topPartners(@RequestParam(defaultValue = "gmv") String orderBy,
                                                         @RequestParam(defaultValue = "20") int limit) {
        return ResponseEntity.ok(analytics.topPartners(orderBy, limit));
    }

    @Operation(summary = "Heatmap покупок 7×24 (день недели × час, UTC)")
    @GetMapping("/api/v1/admin/analytics/order-heatmap")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<HourBucket>> adminOrderHeatmap(@RequestParam(required = false) UUID partnerId,
                                                               @RequestParam(defaultValue = "30d") String period,
                                                               @RequestParam(required = false) String from,
                                                               @RequestParam(required = false) String to) {
        return ResponseEntity.ok(analytics.orderHeatmap(partnerId, AnalyticsWindow.resolve(from, to, period)));
    }

    @Operation(summary = "Партнёр: heatmap своих покупок")
    @GetMapping("/api/v1/partners/me/analytics/order-heatmap")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<HourBucket>> myOrderHeatmap(@RequestParam(defaultValue = "30d") String period) {
        return ResponseEntity.ok(analytics.orderHeatmap(currentPartnerId(), period));
    }

    @Operation(summary = "Heatmap времени публикации боксов (когда партнёры выкладывают)")
    @GetMapping("/api/v1/admin/analytics/listing-heatmap")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<HourBucket>> adminListingHeatmap(@RequestParam(required = false) UUID partnerId,
                                                                 @RequestParam(defaultValue = "30d") String period,
                                                                 @RequestParam(required = false) String from,
                                                                 @RequestParam(required = false) String to) {
        return ResponseEntity.ok(analytics.listingHeatmap(partnerId, AnalyticsWindow.resolve(from, to, period)));
    }

    @Operation(summary = "Партнёр: когда я обычно выкладываю боксы")
    @GetMapping("/api/v1/partners/me/analytics/listing-heatmap")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<HourBucket>> myListingHeatmap(@RequestParam(defaultValue = "30d") String period) {
        return ResponseEntity.ok(analytics.listingHeatmap(currentPartnerId(), period));
    }

    @Operation(summary = "Пиковые часы покупок (упорядочены по count DESC)")
    @GetMapping("/api/v1/admin/analytics/peak-hours")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<List<HourCount>> adminPeakHours(@RequestParam(required = false) UUID partnerId,
                                                           @RequestParam(defaultValue = "30d") String period,
                                                           @RequestParam(required = false) String from,
                                                           @RequestParam(required = false) String to) {
        return ResponseEntity.ok(analytics.peakHours(partnerId, AnalyticsWindow.resolve(from, to, period)));
    }

    @Operation(summary = "Партнёр: свои пиковые часы")
    @GetMapping("/api/v1/partners/me/analytics/peak-hours")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<List<HourCount>> myPeakHours(@RequestParam(defaultValue = "30d") String period) {
        return ResponseEntity.ok(analytics.peakHours(currentPartnerId(), period));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
