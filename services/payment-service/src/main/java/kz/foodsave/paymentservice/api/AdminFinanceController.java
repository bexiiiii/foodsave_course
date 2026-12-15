package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.paymentservice.application.ManualCorrectionService;
import kz.foodsave.paymentservice.application.PayoutService;
import kz.foodsave.paymentservice.application.ReconciliationService;
import kz.foodsave.paymentservice.domain.ReconEntry;
import kz.foodsave.paymentservice.domain.ReconciliationRun;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.shared.security.permission.RequiresPermission;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "Finance (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
public class AdminFinanceController {

    private final ReconciliationService recon;
    private final PayoutService payouts;
    private final ManualCorrectionService corrections;
    private final kz.foodsave.paymentservice.domain.Repos.LedgerRepo ledger;
    private final kz.foodsave.shared.security.stepup.StepUpGuard stepUp;

    public AdminFinanceController(ReconciliationService recon, PayoutService payouts,
                                  ManualCorrectionService corrections,
                                  kz.foodsave.paymentservice.domain.Repos.LedgerRepo ledger,
                                  kz.foodsave.shared.security.stepup.StepUpGuard stepUp) {
        this.recon = recon;
        this.payouts = payouts;
        this.corrections = corrections;
        this.ledger = ledger;
        this.stepUp = stepUp;
    }

    // ── Reconciliation (screen 90) ──
    public record ImportRequest(@NotBlank String provider, @NotNull Instant from, @NotNull Instant to,
                                List<ReconciliationService.ProviderRow> rows) {}

    @Operation(summary = "Импорт отчёта провайдера + авто-сверка")
    @PostMapping("/api/v1/admin/reconciliation/import")
    @RequiresPermission("finance.reconcile")
    public ReconciliationRun importReport(@Valid @RequestBody ImportRequest req) {
        return recon.importReport(req.provider(), req.from(), req.to(), req.rows(), currentAdmin());
    }

    @Operation(summary = "Список сверок")
    @GetMapping("/api/v1/admin/reconciliation/runs")
    public List<ReconciliationRun> runs(@RequestParam(required = false) String provider) {
        return recon.listRuns(provider);
    }

    @Operation(summary = "Несостыковки прогона")
    @GetMapping("/api/v1/admin/reconciliation/runs/{id}/entries")
    public List<ReconEntry> entries(@PathVariable UUID id) {
        return recon.entriesOf(id);
    }

    public record LinkRequest(@NotNull UUID internalTxId) {}

    @Operation(summary = "Привязать вручную")
    @PostMapping("/api/v1/admin/reconciliation/entries/{id}/manual-link")
    @RequiresPermission("finance.reconcile")
    public ReconEntry manualLink(@PathVariable UUID id, @Valid @RequestBody LinkRequest req) {
        return recon.manualLink(id, req.internalTxId(), currentAdmin());
    }

    public record ResolveRequest(@NotBlank String comment) {}

    @Operation(summary = "Отметить как решённое")
    @PostMapping("/api/v1/admin/reconciliation/entries/{id}/resolve")
    @RequiresPermission("finance.reconcile")
    public ReconEntry resolve(@PathVariable UUID id, @Valid @RequestBody ResolveRequest req) {
        return recon.resolve(id, req.comment(), currentAdmin());
    }

    // ── Bulk payout (screen 92) ──
    public record BulkApproveRequest(@NotNull List<UUID> payoutIds) {}

    @Operation(summary = "Массовое одобрение выплат",
            description = "Правило одиночного одобрения действует и здесь: выплату выше порога "
                    + "(foodsave.payouts.large-threshold-kzt) одобрит только SUPER_ADMIN с заголовком X-Step-Up "
                    + "(purpose PAYOUT_APPROVE_LARGE). Без этого такие выплаты не одобряются и возвращаются в "
                    + "skipped[] с reason LARGE_REQUIRES_SUPER_ADMIN или STEP_UP_REQUIRED; остальные проходят. "
                    + "Также в skipped: NOT_FOUND, INVALID_STATUS (не REQUESTED).")
    @PostMapping("/api/v1/admin/payouts/bulk-approve")
    @RequiresPermission("payout.approve")
    public PayoutService.BulkResult bulkApprove(@Valid @RequestBody BulkApproveRequest req) {
        return payouts.bulkApprove(req.payoutIds(), currentAdmin(), largeApprovalRight());
    }

    /** То же правило, что у POST /api/v1/admin/payouts/{id}/approve. */
    private PayoutService.LargeApproval largeApprovalRight() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean isSuper = auth != null && auth.getAuthorities().stream()
                .anyMatch(g -> "ROLE_SUPER_ADMIN".equals(g.getAuthority()));
        if (!isSuper) return PayoutService.LargeApproval.NOT_SUPER_ADMIN;
        return stepUp.isElevated(PayoutController.STEP_UP_PURPOSE)
                ? PayoutService.LargeApproval.ALLOWED
                : PayoutService.LargeApproval.STEP_UP_REQUIRED;
    }

    // ── Manual correction (screen 87) ──
    public record CorrectionRequest(@NotNull UUID partnerId, UUID orderId, @NotNull BigDecimal amount,
                                    boolean credit, @NotBlank String reason) {}

    @Operation(summary = "Ручная финансовая корректировка")
    @PostMapping("/api/v1/admin/transactions/manual-correction")
    @RequiresPermission("finance.adjust")
    public Object manualCorrection(@Valid @RequestBody CorrectionRequest req) {
        return corrections.apply(req.partnerId(), req.orderId(), req.amount(),
                req.credit(), req.reason(), currentAdmin());
    }

    // ── Долги по комиссии (наличные заказы) ──

    /**
     * При оплате наличными платформа не удерживает свою долю: деньги целиком
     * остаются в кассе заведения. Комиссия копится долгом, и админке нужен
     * список, по кому и сколько собирать.
     */
    public record CommissionDebt(UUID partnerId, BigDecimal owed) {}

    @Operation(summary = "Долг заведений по комиссии")
    @GetMapping("/api/v1/admin/commission-debts")
    public List<CommissionDebt> commissionDebts(
            @RequestParam(defaultValue = "true") boolean onlyOwing) {
        return ledger.commissionOwedByPartner().stream()
                .map(row -> new CommissionDebt((UUID) row[0], (BigDecimal) row[1]))
                .filter(d -> !onlyOwing || d.owed().signum() > 0)
                .sorted((a, b) -> b.owed().compareTo(a.owed()))
                .toList();
    }

    public record SettleRequest(@NotNull BigDecimal amount, String reason) {}

    @Operation(summary = "Отметить, что заведение перечислило комиссию")
    @PostMapping("/api/v1/admin/commission-debts/{partnerId}/settle")
    @RequiresPermission("finance.adjust")
    public Object settleCommission(@PathVariable UUID partnerId,
                                   @Valid @RequestBody SettleRequest req) {
        String reason = req.reason() == null || req.reason().isBlank()
                ? "Оплата комиссии" : req.reason();
        return corrections.apply(partnerId, null, req.amount(), true, reason, currentAdmin());
    }

    private static UUID currentAdmin() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No admin principal"));
    }
}
