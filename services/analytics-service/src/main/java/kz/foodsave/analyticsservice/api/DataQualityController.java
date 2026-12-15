package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.DataQualityService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin-only release guardrail; no customer identifiers are returned. */
@RestController
@RequestMapping("/api/v1/admin/analytics/data-quality")
@Tag(name = "Admin BI")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class DataQualityController {

    private final DataQualityService quality;

    public DataQualityController(DataQualityService quality) {
        this.quality = quality;
    }

    @Operation(summary = "Release gate: качество событий, checkout attribution и серверный факт выдачи")
    @GetMapping
    public DataQualityService.Snapshot snapshot(@RequestParam(defaultValue = "7") int days) {
        return quality.snapshot(days);
    }
}
