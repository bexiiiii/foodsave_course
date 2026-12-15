package kz.foodsave.commissionservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.commissionservice.application.CommissionService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/commissions")
@Tag(name = "Commissions (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class CommissionAdminController {

    private static final String STEP_UP_PURPOSE = "COMMISSION_GLOBAL_UPDATE";

    private final CommissionService service;
    private final kz.foodsave.shared.security.stepup.StepUpGuard stepUp;

    public CommissionAdminController(CommissionService service,
                                     kz.foodsave.shared.security.stepup.StepUpGuard stepUp) {
        this.service = service;
        this.stepUp = stepUp;
    }

    public record RateRequest(
            @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal ratePercent
    ) {}

    /** source — откуда ставка: PARTNER, CATEGORY или GLOBAL (новое поле, старые клиенты его не читают). */
    public record RateResponse(BigDecimal ratePercent, boolean override, String source) {
        public RateResponse(BigDecimal ratePercent, boolean override) {
            this(ratePercent, override, null);
        }
    }

    @Operation(summary = "Get current global commission rate")
    @GetMapping("/global")
    public ResponseEntity<RateResponse> getGlobal() {
        return ResponseEntity.ok(new RateResponse(service.globalRate(), false));
    }

    @Operation(summary = "Update global commission rate — requires step-up auth")
    @PutMapping("/global")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<RateResponse> setGlobal(@Valid @RequestBody RateRequest req) {
        if (!stepUp.isElevated(STEP_UP_PURPOSE)) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException(
                    "STEP_UP_REQUIRED",
                    "X-Step-Up header with purpose " + STEP_UP_PURPOSE + " is required");
        }
        BigDecimal r = service.updateGlobalRate(req.ratePercent(), currentAdmin());
        return ResponseEntity.ok(new RateResponse(r, false));
    }

    public record PartnerRate(UUID partnerId, BigDecimal ratePercent, java.time.Instant updatedAt) {}

    @Operation(summary = "Заведения с индивидуальной ставкой (остальные — по глобальной)")
    @GetMapping("/partners")
    public java.util.List<PartnerRate> listPartnerRates() {
        return service.listOverrides().stream()
                .map(o -> new PartnerRate(o.getPartnerId(), o.getRatePercent(), o.getUpdatedAt()))
                .toList();
    }

    @Operation(summary = "Действующая ставка заведения",
            description = "Индивидуальная → ставка категории заведения → глобальная. source говорит, какая сработала.")
    @GetMapping("/partners/{id}")
    public ResponseEntity<RateResponse> getPartnerRate(@PathVariable UUID id) {
        var eff = service.effectiveFor(id);
        return ResponseEntity.ok(new RateResponse(eff.rate(), eff.override(), eff.source()));
    }

    @Operation(summary = "Upsert partner-specific override rate")
    @PutMapping("/partners/{id}")
    public ResponseEntity<RateResponse> setPartnerRate(@PathVariable UUID id, @Valid @RequestBody RateRequest req) {
        BigDecimal r = service.upsertOverride(id, req.ratePercent(), currentAdmin());
        return ResponseEntity.ok(new RateResponse(r, true));
    }

    @Operation(summary = "Remove partner override (revert to global)")
    @DeleteMapping("/partners/{id}")
    public ResponseEntity<Void> removeOverride(@PathVariable UUID id) {
        service.removeOverride(id, currentAdmin());
        return ResponseEntity.noContent().build();
    }

    // ───────────────────── комиссия по категориям (screen 91) ─────────────────────

    public record CategoryRate(UUID categoryId, BigDecimal ratePercent) {}

    @Operation(summary = "Список ставок по категориям заведений")
    @GetMapping("/categories")
    public java.util.List<CategoryRate> listCategoryRates() {
        return service.listCategoryRates().stream()
                .map(c -> new CategoryRate(c.getCategoryId(), c.getRatePercent())).toList();
    }

    @Operation(summary = "Задать ставку для категории заведения")
    @PutMapping("/categories/{categoryId}")
    public ResponseEntity<RateResponse> setCategoryRate(@PathVariable UUID categoryId,
                                                        @Valid @RequestBody RateRequest req) {
        BigDecimal r = service.upsertCategoryRate(categoryId, req.ratePercent(), currentAdmin());
        return ResponseEntity.ok(new RateResponse(r, true));
    }

    @Operation(summary = "Удалить ставку категории (вернуть к глобальной)")
    @DeleteMapping("/categories/{categoryId}")
    public ResponseEntity<Void> removeCategoryRate(@PathVariable UUID categoryId) {
        service.removeCategoryRate(categoryId, currentAdmin());
        return ResponseEntity.noContent().build();
    }

    // ───────────────────── история изменений ─────────────────────

    public record HistoryRow(UUID id, String scope, UUID partnerId, UUID categoryId,
                             BigDecimal oldRate, BigDecimal newRate,
                             java.time.Instant changedAt, UUID changedBy) {
        static HistoryRow from(kz.foodsave.commissionservice.domain.CommissionHistory h) {
            return new HistoryRow(h.getId(), h.getScope(), h.getPartnerId(), h.getCategoryId(),
                    h.getOldRate(), h.getNewRate(), h.getChangedAt(), h.getChangedBy());
        }
    }

    @Operation(summary = "История изменений ставок",
            description = "Глобальная ставка, ставки заведений и категорий. Новые сверху (если не передан sort). "
                    + "Фильтры необязательны: scope=GLOBAL|PARTNER|CATEGORY, partnerId, categoryId. "
                    + "При удалении индивидуальной ставки/ставки категории newRate — глобальная на тот момент.")
    @GetMapping("/history")
    public org.springframework.data.domain.Page<HistoryRow> history(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String scope,
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID partnerId,
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID categoryId,
            @org.springframework.data.web.PageableDefault(size = 50) org.springframework.data.domain.Pageable pageable) {
        kz.foodsave.commissionservice.domain.CommissionHistory.Scope parsed = null;
        if (scope != null && !scope.isBlank()) {
            try {
                parsed = kz.foodsave.commissionservice.domain.CommissionHistory.Scope.valueOf(
                        scope.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new FoodSaveException("BAD_REQUEST", "Unknown scope: " + scope);
            }
        }
        return service.history(parsed, partnerId, categoryId, pageable).map(HistoryRow::from);
    }

    private static UUID currentAdmin() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No admin principal"));
    }
}
