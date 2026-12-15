package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.boxservice.api.dto.TemplateScheduleDtos;
import kz.foodsave.boxservice.domain.BoxScheduleRule;
import kz.foodsave.boxservice.domain.BoxScheduleRuleRepository;
import kz.foodsave.boxservice.domain.BoxTemplate;
import kz.foodsave.boxservice.domain.BoxTemplateRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Admin-обзор расписаний боксов всех партнёров (screen 57). */
@RestController
@RequestMapping("/api/v1/admin/box-schedule-rules")
@Tag(name = "Box Schedule (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminBoxScheduleController {

    private final BoxScheduleRuleRepository rules;
    private final BoxTemplateRepository templates;

    public AdminBoxScheduleController(BoxScheduleRuleRepository rules, BoxTemplateRepository templates) {
        this.rules = rules;
        this.templates = templates;
    }

    /** Правило расписания + название шаблона, чтобы админке не ходить за ним отдельно. */
    public record AdminRuleResponse(
            UUID id, UUID partnerId, UUID templateId, String templateName, String name, String cadence,
            int weekdaysMask, Integer intervalDays, LocalTime runTime, int quantity,
            LocalDate startDate, LocalDate endDate, boolean active,
            Instant nextRunAt, Instant lastRunAt, Instant createdAt) {

        static AdminRuleResponse from(BoxScheduleRule r, String templateName) {
            var base = TemplateScheduleDtos.RuleResponse.from(r);
            return new AdminRuleResponse(base.id(), base.partnerId(), base.templateId(), templateName,
                    base.name(), base.cadence(), base.weekdaysMask(), base.intervalDays(), base.runTime(),
                    base.quantity(), base.startDate(), base.endDate(), base.active(),
                    base.nextRunAt(), base.lastRunAt(), base.createdAt());
        }
    }

    @Operation(summary = "Все правила расписания (по всем партнёрам)")
    @GetMapping
    @Transactional(readOnly = true)
    public Page<AdminRuleResponse> list(Pageable pageable) {
        Page<BoxScheduleRule> page = rules.findAllByOrderByCreatedAtDesc(pageable);
        var ids = page.getContent().stream().map(BoxScheduleRule::getTemplateId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        Map<UUID, String> names = templates.findAllById(ids).stream()
                .collect(Collectors.toMap(BoxTemplate::getId, BoxTemplate::getName, (a, b) -> a));
        return page.map(r -> AdminRuleResponse.from(r, names.get(r.getTemplateId())));
    }
}
