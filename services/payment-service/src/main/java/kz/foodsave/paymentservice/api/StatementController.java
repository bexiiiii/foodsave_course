package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.application.StatementService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.export.Exports;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@Tag(name = "Statements")
public class StatementController {

    private final StatementService statements;

    public StatementController(StatementService statements) {
        this.statements = statements;
    }

    @Operation(summary = "Выписка партнёра (CSV/PDF)")
    @GetMapping("/api/v1/partners/me/statement")
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER')")
    public ResponseEntity<byte[]> myStatement(
            @RequestParam Instant from, @RequestParam Instant to,
            @RequestParam(defaultValue = "FULL") StatementService.Type type,
            @RequestParam(defaultValue = "csv") String format) {
        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("FORBIDDEN", "No partner_id in JWT"));
        return Exports.respond(Exports.parse(format), statements.build(partnerId, from, to, type));
    }

    @Operation(summary = "Выписка партнёра (admin)")
    @GetMapping("/api/v1/admin/partners/{partnerId}/statement")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
    public ResponseEntity<byte[]> adminStatement(
            @PathVariable UUID partnerId,
            @RequestParam Instant from, @RequestParam Instant to,
            @RequestParam(defaultValue = "FULL") StatementService.Type type,
            @RequestParam(defaultValue = "csv") String format) {
        return Exports.respond(Exports.parse(format), statements.build(partnerId, from, to, type));
    }
}
