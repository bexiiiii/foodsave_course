package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.adminplatform.application.IntegrationStatusService;
import kz.foodsave.adminplatform.domain.IntegrationStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/integrations")
@Tag(name = "Integration Center")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class IntegrationController {

    private final IntegrationStatusService service;

    public IntegrationController(IntegrationStatusService service) {
        this.service = service;
    }

    public record UpsertRequest(@NotBlank String section, @NotBlank String name,
                                @NotBlank String status, String detail) {}

    @Operation(summary = "Состояние интеграций (POS/Payment/Push)")
    @GetMapping
    public Map<String, List<IntegrationStatus>> overview() {
        return service.overview();
    }

    @Operation(summary = "Обновить статус интеграции")
    @PutMapping
    public IntegrationStatus upsert(@Valid @RequestBody UpsertRequest req) {
        return service.upsert(req.section(), req.name(), req.status(), req.detail());
    }
}
