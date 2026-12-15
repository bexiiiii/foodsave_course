package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.application.LedgerIntegrityService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Finance (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
public class AdminLedgerIntegrityController {

    private final LedgerIntegrityService integrity;

    public AdminLedgerIntegrityController(LedgerIntegrityService integrity) {
        this.integrity = integrity;
    }

    @Operation(summary = "Проверка цепочки хешей леджера партнёров")
    @GetMapping("/api/v1/admin/reconciliation/ledger-integrity")
    public LedgerIntegrityService.Integrity verify() {
        return integrity.verify();
    }
}
