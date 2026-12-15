package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.partnerservice.application.PartnerDashboardService;
import kz.foodsave.partnerservice.application.PartnerService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Production-grade dashboard для partner-shell.
 * Параллельный fetch из 3 gRPC backends с per-call timeout 200ms — см. PartnerDashboardService.
 */
@RestController
@RequestMapping("/api/v1/partners/me")
@Tag(name = "Partner Dashboard")
public class PartnerDashboardController {

    private final PartnerService partners;
    private final PartnerDashboardService aggregator;

    public PartnerDashboardController(PartnerService partners, PartnerDashboardService aggregator) {
        this.partners = partners;
        this.aggregator = aggregator;
    }

    public record TodayMetrics(int ordersTotal, int ordersPending, int ordersReady, int ordersCompleted,
                               BigDecimal revenueToday, BigDecimal avgOrderValue) {}
    public record BalanceWidget(BigDecimal available, BigDecimal onHoldT3, Instant lastPayoutAt) {}
    public record BoxesWidget(int active, int soldOut, int lowStock) {}
    public record ReviewsWidget(BigDecimal currentRating, long reviewCount) {}
    public record ActivityWidget(String tier, long orders, double growthPct) {}
    public record Alert(String type, String message, UUID resourceId) {}

    public record DashboardResponse(
            UUID partnerId, String partnerName, String partnerStatus,
            TodayMetrics today,
            BalanceWidget balance,          // null для не-owner; payment-service ещё не реализован
            BoxesWidget boxes,
            ReviewsWidget reviews,
            ActivityWidget activity,        // null для не-owner — сотрудник не должен видеть тренд продаж заведения
            List<Alert> alerts
    ) {}

    @Operation(summary = "Aggregated dashboard for partner-shell home screen")
    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<DashboardResponse> dashboard() {
        UUID keycloakId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        var partner = partners.byKeycloakId(keycloakId);

        PartnerDashboardService.DashboardData data = aggregator.fetch(partner.getId());

        TodayMetrics todayDto = new TodayMetrics(
                data.today().total(), data.today().pending(), data.today().ready(),
                data.today().completed(),
                // Сотрудник на выдаче видит очередь, но не деньги заведения.
                staffOnly() ? null : data.today().revenue(),
                staffOnly() ? null : data.today().avgOrderValue());
        BoxesWidget boxesDto = new BoxesWidget(data.boxes().active(), data.boxes().soldOut(), 0);
        ReviewsWidget reviewsDto = new ReviewsWidget(
                data.reviews().currentRating(), data.reviews().reviewCount());
        ActivityWidget activityDto = staffOnly() ? null : new ActivityWidget(
                data.activity().tier(), data.activity().orders(), data.activity().growthPct());

        return ResponseEntity.ok(new DashboardResponse(
                partner.getId(), partner.getName(), partner.getStatus().name(),
                todayDto,
                // balance — null до момента имплементации payment-service
                null,
                boxesDto,
                reviewsDto,
                activityDto,
                List.of()
        ));
    }

    private static boolean staffOnly() {
        return SecurityUtils.hasRole("PARTNER_STAFF") && !SecurityUtils.hasRole("PARTNER")
                && !SecurityUtils.hasRole("PARTNER_OWNER") && !SecurityUtils.hasRole("PARTNER_MANAGER");
    }
}
