package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.adminplatform.api.dto.AdminPlatformDtos;
import kz.foodsave.adminplatform.application.AutomationService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/automation")
@Tag(name = "Automation Rules")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AutomationController {

    private final AutomationService automation;

    public AutomationController(AutomationService automation) {
        this.automation = automation;
    }

    @Operation(summary = "Список правил автоматизации")
    @GetMapping("/rules")
    public List<AdminPlatformDtos.RuleResponse> list(
            @RequestParam(defaultValue = "false") boolean includeDeleted) {
        return automation.list(includeDeleted).stream().map(AdminPlatformDtos.RuleResponse::from).toList();
    }

    @Operation(summary = "Создать правило")
    @PostMapping("/rules")
    public AdminPlatformDtos.RuleResponse create(@Valid @RequestBody AdminPlatformDtos.CreateRuleRequest req) {
        var r = automation.create(req.name(), req.triggerType(), req.conditionOp(), req.conditionValue(),
                req.actionType(), req.actionConfig(), req.active(), currentAdminId());
        return AdminPlatformDtos.RuleResponse.from(r);
    }

    @Operation(summary = "Правило по id")
    @GetMapping("/rules/{id}")
    public AdminPlatformDtos.RuleResponse get(@PathVariable UUID id) {
        return AdminPlatformDtos.RuleResponse.from(automation.get(id));
    }

    @Operation(summary = "Пауза / активация правила")
    @PatchMapping("/rules/{id}/active")
    public AdminPlatformDtos.RuleResponse setActive(@PathVariable UUID id, @RequestParam boolean active) {
        return AdminPlatformDtos.RuleResponse.from(automation.setActive(id, active));
    }

    @Operation(summary = "Удалить правило (мягко: выключается и остаётся в истории с причиной)")
    @DeleteMapping("/rules/{id}")
    public void delete(@PathVariable UUID id, @RequestParam(required = false) String reason) {
        automation.delete(id, reason);
    }

    @Operation(summary = "Dry-run превью правила (без выполнения действия)")
    @PostMapping("/rules/{id}/dry-run")
    public AdminPlatformDtos.ExecutionResponse dryRun(@PathVariable UUID id) {
        return AdminPlatformDtos.ExecutionResponse.from(automation.dryRun(id));
    }

    @Operation(summary = "История срабатываний правила")
    @GetMapping("/rules/{id}/executions")
    public Page<AdminPlatformDtos.ExecutionResponse> executions(@PathVariable UUID id, Pageable pageable) {
        return automation.executions(id, pageable).map(AdminPlatformDtos.ExecutionResponse::from);
    }

    private static UUID currentAdminId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject"));
    }
}
