package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.boxservice.api.dto.TemplateScheduleDtos;
import kz.foodsave.boxservice.application.BoxScheduleService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "Box Schedule")
@PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
public class BoxScheduleController {

    private final BoxScheduleService schedule;

    public BoxScheduleController(BoxScheduleService schedule) {
        this.schedule = schedule;
    }

    @Operation(summary = "Список правил расписания")
    @GetMapping("/api/v1/box-schedule-rules")
    public List<TemplateScheduleDtos.RuleResponse> list() {
        return schedule.list(currentPartnerId()).stream()
                .map(TemplateScheduleDtos.RuleResponse::from).toList();
    }

    @Operation(summary = "Создать правило расписания (превью следующего запуска в nextRunAt)")
    @PostMapping("/api/v1/box-schedule-rules")
    public ResponseEntity<TemplateScheduleDtos.RuleResponse> create(
            @Valid @RequestBody TemplateScheduleDtos.CreateRuleRequest req) {
        var rule = schedule.create(currentPartnerId(), req.templateId(), req.name(), req.cadence(),
                req.weekdaysMask(), req.intervalDays(), req.runTime(), req.quantity(),
                req.startDate(), req.endDate(), req.active());
        return ResponseEntity.ok(TemplateScheduleDtos.RuleResponse.from(rule));
    }

    @Operation(summary = "Правило по id")
    @GetMapping("/api/v1/box-schedule-rules/{id}")
    public TemplateScheduleDtos.RuleResponse get(@PathVariable UUID id) {
        return TemplateScheduleDtos.RuleResponse.from(schedule.get(currentPartnerId(), id));
    }

    @Operation(summary = "Пауза / возобновление правила")
    @PatchMapping("/api/v1/box-schedule-rules/{id}/active")
    public TemplateScheduleDtos.RuleResponse setActive(@PathVariable UUID id,
                                                       @RequestParam boolean active) {
        return TemplateScheduleDtos.RuleResponse.from(schedule.setActive(currentPartnerId(), id, active));
    }

    @Operation(summary = "Удалить правило")
    @DeleteMapping("/api/v1/box-schedule-rules/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        schedule.delete(currentPartnerId(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "История автоматически созданных боксов")
    @GetMapping("/api/v1/box-schedule-runs")
    public Page<TemplateScheduleDtos.RunResponse> runs(
            @RequestParam(required = false) UUID ruleId, Pageable pageable) {
        return schedule.runs(currentPartnerId(), ruleId, pageable)
                .map(TemplateScheduleDtos.RunResponse::from);
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
