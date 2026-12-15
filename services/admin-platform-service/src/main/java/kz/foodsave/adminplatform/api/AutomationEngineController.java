package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.adminplatform.api.dto.AdminPlatformDtos;
import kz.foodsave.adminplatform.application.AuditService;
import kz.foodsave.adminplatform.application.automation.AutomationEngine;
import kz.foodsave.adminplatform.domain.ActionType;
import kz.foodsave.adminplatform.domain.AutomationEngineRepositories.AutomationLogRepository;
import kz.foodsave.adminplatform.domain.AutomationExecution;
import kz.foodsave.adminplatform.domain.AutomationRule;
import kz.foodsave.adminplatform.domain.ConditionOp;
import kz.foodsave.adminplatform.domain.Repositories.AutomationRuleRepository;
import kz.foodsave.adminplatform.domain.TriggerType;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Движок автоматизаций для конструктора правил: правка правила, проверка на данных,
 * запуск сейчас, журнал запусков всех правил и сводка по дням.
 */
@RestController
@RequestMapping("/api/v1/admin/automation")
@Tag(name = "Automation Rules")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AutomationEngineController {

    private final AutomationRuleRepository rules;
    private final AutomationLogRepository log;
    private final AutomationEngine engine;
    private final AuditService audit;

    public AutomationEngineController(AutomationRuleRepository rules, AutomationLogRepository log,
                                      AutomationEngine engine, AuditService audit) {
        this.rules = rules;
        this.log = log;
        this.engine = engine;
        this.audit = audit;
    }

    public record UpdateRuleRequest(@NotBlank @Size(max = 255) String name, @NotNull TriggerType triggerType,
                                    ConditionOp conditionOp, BigDecimal conditionValue,
                                    @NotNull ActionType actionType, String actionConfig) {}

    /** Строка журнала запусков. source: EVENT, SCHEDULE, MANUAL, PREVIEW. */
    public record LogRow(UUID id, UUID ruleId, String ruleName, String triggerType, String actionType,
                         String objectType, UUID objectId, String objectLabel, String result, String detail,
                         boolean dryRun, String source, Instant executedAt) {}

    public record DayStat(LocalDate day, long success, long failed, long skipped) {}

    public record RuleStat(UUID ruleId, long runs, long failed, Instant lastAt) {}

    public record Stats(int days, List<DayStat> daily, List<RuleStat> rules) {}

    @Operation(summary = "Изменить правило")
    @PutMapping("/rules/{id}")
    @Transactional
    public AdminPlatformDtos.RuleResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateRuleRequest req) {
        AutomationRule r = rule(id);
        if (r.isDeleted()) throw new ConflictException("RULE_DELETED", "Правило удалено");
        String before = r.summary();
        r.reconfigure(req.name().trim(), req.triggerType(), req.conditionOp(), req.conditionValue(),
                req.actionType(), req.actionConfig());
        rules.save(r);
        audit.record("AUTOMATION_RULE_UPDATE", "AUTOMATION_RULE", id.toString(), before, r.summary(), null);
        return AdminPlatformDtos.RuleResponse.from(r);
    }

    @Operation(summary = "Проверить правило на данных без действий",
            description = "Плановое — на текущих данных, событийное — на событиях за 30 дней.")
    @PostMapping("/rules/{id}/preview")
    public AutomationEngine.RunResult preview(@PathVariable UUID id) {
        AutomationRule r = rule(id);
        if (!r.getTriggerType().supported()) throw unsupported();
        return r.getTriggerType().scheduled() ? engine.runScheduled(r, "PREVIEW", true) : engine.previewEvents(r);
    }

    @Operation(summary = "Запустить плановое правило сейчас (с действиями)")
    @PostMapping("/rules/{id}/run")
    public AutomationEngine.RunResult run(@PathVariable UUID id) {
        AutomationRule r = rule(id);
        if (r.isDeleted()) throw new ConflictException("RULE_DELETED", "Правило удалено");
        if (!r.getTriggerType().scheduled()) {
            throw new FoodSaveException("VALIDATION_ERROR", "Правило срабатывает по событию — запуск вручную не нужен");
        }
        audit.record("AUTOMATION_RULE_RUN", "AUTOMATION_RULE", id.toString(), null, r.summary(), null);
        return engine.runScheduled(r, "MANUAL", false);
    }

    @Operation(summary = "Журнал запусков всех правил")
    @GetMapping("/executions")
    public Page<LogRow> executions(@RequestParam(required = false) UUID ruleId,
                                   @RequestParam(required = false) String result,
                                   @RequestParam(required = false) String source,
                                   @RequestParam(required = false) String from,
                                   @RequestParam(required = false) String to,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "50") int size) {
        Specification<AutomationExecution> spec = (root, q, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (ruleId != null) p.add(cb.equal(root.get("ruleId"), ruleId));
            if (result != null && !result.isBlank()) p.add(cb.equal(root.get("result"), result));
            if (source != null && !source.isBlank()) p.add(cb.equal(root.get("source"), source));
            if (from != null && !from.isBlank()) p.add(cb.greaterThanOrEqualTo(root.get("executedAt"), day(from)));
            if (to != null && !to.isBlank()) p.add(cb.lessThan(root.get("executedAt"), day(to).plus(Duration.ofDays(1))));
            return cb.and(p.toArray(new Predicate[0]));
        };
        Map<UUID, String> names = new HashMap<>();
        rules.findAll().forEach(r -> names.put(r.getId(), r.getName()));
        return log.findAll(spec, PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200),
                        Sort.by(Sort.Direction.DESC, "executedAt")))
                .map(e -> new LogRow(e.getId(), e.getRuleId(), names.getOrDefault(e.getRuleId(), "Удалённое правило"),
                        e.getTriggerType(), e.getActionType(), e.getObjectType(), e.getObjectId(), e.getObjectLabel(),
                        e.getResult(), e.getDetail(), e.isDryRun(), e.getSource(), e.getExecutedAt()));
    }

    @Operation(summary = "Запуски по дням и по правилам за последние N дней")
    @GetMapping("/stats")
    public Stats stats(@RequestParam(defaultValue = "14") int days) {
        int n = Math.max(1, Math.min(days, 90));
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Almaty"));
        LocalDate first = today.minusDays(n - 1L);
        Instant after = first.atStartOfDay(java.time.ZoneId.of("Asia/Almaty")).toInstant();
        Map<LocalDate, long[]> byDay = new HashMap<>();
        for (Object[] r : log.daily(after)) {
            LocalDate d = r[0] instanceof LocalDate ld ? ld : r[0] instanceof java.sql.Date sd ? sd.toLocalDate()
                    : LocalDate.parse(r[0].toString().substring(0, 10));
            long[] acc = byDay.computeIfAbsent(d, k -> new long[3]);
            long c = ((Number) r[2]).longValue();
            switch (String.valueOf(r[1])) {
                case "SUCCESS" -> acc[0] += c;
                case "FAILED" -> acc[1] += c;
                default -> acc[2] += c;
            }
        }
        List<DayStat> daily = new ArrayList<>(n);
        for (LocalDate d = first; !d.isAfter(today); d = d.plusDays(1)) {
            long[] acc = byDay.getOrDefault(d, new long[3]);
            daily.add(new DayStat(d, acc[0], acc[1], acc[2]));
        }
        List<RuleStat> per = new ArrayList<>();
        for (Object[] r : log.perRule(after)) {
            Object last = r[3];
            Instant at = last instanceof Instant i ? i : last instanceof java.sql.Timestamp ts ? ts.toInstant()
                    : last instanceof java.time.OffsetDateTime odt ? odt.toInstant() : null;
            per.add(new RuleStat(r[0] instanceof UUID u ? u : UUID.fromString(r[0].toString()),
                    ((Number) r[1]).longValue(), ((Number) r[2]).longValue(), at));
        }
        return new Stats(n, daily, per);
    }

    private AutomationRule rule(UUID id) {
        return rules.findById(id).orElseThrow(() -> new NotFoundException("AutomationRule", id.toString()));
    }

    private static FoodSaveException unsupported() {
        return new FoodSaveException("VALIDATION_ERROR", "Этот триггер из старой версии конструктора — пересоздайте правило");
    }

    private static Instant day(String s) {
        try {
            return LocalDate.parse(s).atStartOfDay(java.time.ZoneId.of("Asia/Almaty")).toInstant();
        } catch (Exception e) {
            throw new FoodSaveException("VALIDATION_ERROR", "Дата в формате YYYY-MM-DD");
        }
    }
}
