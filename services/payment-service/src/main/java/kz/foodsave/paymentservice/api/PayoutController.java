package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import kz.foodsave.paymentservice.application.LedgerService;
import kz.foodsave.paymentservice.application.PayoutService;
import kz.foodsave.paymentservice.domain.Payout;
import kz.foodsave.paymentservice.domain.PayoutAccount;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.shared.security.stepup.StepUpGuard;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Payouts")
public class PayoutController {

    static final String STEP_UP_PURPOSE = "PAYOUT_APPROVE_LARGE";

    private final PayoutService payouts;
    private final StepUpGuard stepUp;
    private final kz.foodsave.paymentservice.application.PayoutHistoryService history;

    public PayoutController(PayoutService payouts, StepUpGuard stepUp,
                            kz.foodsave.paymentservice.application.PayoutHistoryService history) {
        this.payouts = payouts;
        this.stepUp = stepUp;
        this.history = history;
    }

    // ────────────────────────── DTOs ──────────────────────────

    public record AccountRequest(
            @NotBlank String bankName,
            @NotBlank @Pattern(regexp = "KZ[A-Z0-9]{18,32}") String iban,
            @NotBlank @Pattern(regexp = "\\d{12}") String bin,
            @NotBlank String beneficiary
    ) {}

    public record AccountResponse(UUID id, String bankName, String iban, String bin,
                                  String beneficiary, boolean verified) {
        static AccountResponse from(PayoutAccount a) {
            return new AccountResponse(a.getId(), a.getBankName(), a.getIban(), a.getBin(),
                    a.getBeneficiary(), a.isVerified());
        }
    }

    public record BalanceResponse(BigDecimal available, BigDecimal onHoldT3) {
        static BalanceResponse from(LedgerService.Balance b) {
            return new BalanceResponse(b.available(), b.onHold());
        }
    }

    public record PayoutResponse(UUID id, UUID partnerId, BigDecimal amount, BigDecimal fee,
                                 BigDecimal netAmount, Payout.Status status,
                                 String bankReference, String rejectReason) {
        static PayoutResponse from(Payout p) {
            return new PayoutResponse(p.getId(), p.getPartnerId(), p.getAmount(), p.getFee(),
                    p.getNetAmount(), p.getStatus(), p.getBankReference(), p.getRejectReason());
        }
    }

    public record RejectRequest(@NotBlank String reason) {}
    public record MarkPaidRequest(@NotBlank String bankReference) {}

    // ────────────────────────── Partner (OWNER) ──────────────────────────

    @Operation(summary = "Get my balance (available + on hold T+3)")
    @GetMapping("/partners/me/balance")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<BalanceResponse> myBalance() {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(BalanceResponse.from(payouts.balance(partnerId)));
    }

    @Operation(
            summary = "Мои реквизиты для выплат",
            description = """
                    Счёт, на который заведение получает деньги. Существовал только PUT,
                    поэтому экран «Реквизиты для выплат» не мог показать, что уже сохранено.

                    204 — счёт ещё не заводили. verified=false означает, что реквизиты
                    приняты, но не подтверждены: выплату по ним запросить нельзя.
                    """)
    @GetMapping("/partners/me/payout-account")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<AccountResponse> myAccount() {
        PayoutAccount account = payouts.accountOf(currentPartnerId());
        return account == null ? ResponseEntity.noContent().build()
                : ResponseEntity.ok(AccountResponse.from(account));
    }

    @Operation(summary = "Setup / update payout account (resets verification)")
    @PutMapping("/partners/me/payout-account")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<AccountResponse> upsertAccount(@Valid @RequestBody AccountRequest req) {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(AccountResponse.from(payouts.upsertAccount(
                partnerId, req.bankName(), req.iban(), req.bin(), req.beneficiary())));
    }

    @Operation(summary = "Request payout of available balance")
    @PostMapping("/partners/me/payouts")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<PayoutResponse> requestPayout() {
        UUID partnerId = currentPartnerId();
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElseThrow();
        return ResponseEntity.ok(PayoutResponse.from(payouts.request(partnerId, userId)));
    }

    @Operation(summary = "My payout history")
    @GetMapping("/partners/me/payouts")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER')")
    public ResponseEntity<List<PayoutResponse>> myPayouts() {
        UUID partnerId = currentPartnerId();
        return ResponseEntity.ok(payouts.myPayouts(partnerId).stream()
                .map(PayoutResponse::from).toList());
    }

    // ────────────────────────── Admin ──────────────────────────

    @Operation(summary = "Admin: verify partner payout account")
    @PostMapping("/admin/partners/{partnerId}/payout-account/verify")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<AccountResponse> verify(@PathVariable UUID partnerId) {
        UUID adminId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElseThrow();
        return ResponseEntity.ok(AccountResponse.from(payouts.verifyAccount(partnerId, adminId)));
    }

    @Operation(summary = "Admin: approve payout. >500k ₸ требует SUPER_ADMIN + step-up")
    @PostMapping("/admin/payouts/{id}/approve")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<PayoutResponse> approve(@PathVariable UUID id) {
        Payout existing = payouts.byId(id);
        if (payouts.requiresLargeApproval(existing)) {
            // SUPER_ADMIN check
            boolean isSuper = org.springframework.security.core.context.SecurityContextHolder
                    .getContext().getAuthentication().getAuthorities().stream()
                    .anyMatch(g -> "ROLE_SUPER_ADMIN".equals(g.getAuthority()));
            if (!isSuper) {
                throw new FoodSaveException("FORBIDDEN", "Large payout requires SUPER_ADMIN");
            }
            if (!stepUp.isElevated(STEP_UP_PURPOSE)) {
                throw new FoodSaveException("STEP_UP_REQUIRED",
                        "X-Step-Up header with purpose " + STEP_UP_PURPOSE + " is required");
            }
        }
        UUID adminId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElseThrow();
        return ResponseEntity.ok(PayoutResponse.from(payouts.approve(id, adminId)));
    }

    @Operation(summary = "Admin: reject payout (balance returns to partner ledger)")
    @PostMapping("/admin/payouts/{id}/reject")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<PayoutResponse> reject(@PathVariable UUID id, @Valid @RequestBody RejectRequest req) {
        UUID adminId = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElseThrow();
        return ResponseEntity.ok(PayoutResponse.from(payouts.reject(id, adminId, req.reason())));
    }

    @Operation(summary = "Admin: журнал выплаты",
            description = """
                    Кто и когда что сделал с выплатой, новые сверху. action: PAYOUT_REQUEST,
                    PAYOUT_APPROVE, PAYOUT_REJECT, PAYOUT_MARK_PAID, PAYOUT_FAIL, LEDGER_PAYOUT_DEBIT.
                    source: AUDIT — запись журнала; LEDGER — проводка; PAYOUT — шаг восстановлен по полям
                    выплаты (для выплат, решённых до появления журнала; время одобрения там null).
                    beforeData / afterData — JSON-объекты (status, reason, bankReference, amount) или null.
                    """)
    @GetMapping("/admin/payouts/{id}/audit")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<List<kz.foodsave.paymentservice.application.PayoutHistoryService.Entry>> audit(
            @PathVariable UUID id) {
        return ResponseEntity.ok(history.history(id));
    }

    @Operation(summary = "Admin: mark payout as PAID (after bank transfer completed)")
    @PostMapping("/admin/payouts/{id}/mark-paid")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<PayoutResponse> markPaid(@PathVariable UUID id, @Valid @RequestBody MarkPaidRequest req) {
        return ResponseEntity.ok(PayoutResponse.from(payouts.markPaid(id, req.bankReference())));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
