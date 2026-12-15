package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.ActionType;
import kz.foodsave.adminplatform.domain.AutomationExecution;
import kz.foodsave.adminplatform.domain.AutomationRule;
import kz.foodsave.adminplatform.domain.ConditionOp;
import kz.foodsave.adminplatform.domain.Repositories.AutomationExecutionRepository;
import kz.foodsave.adminplatform.domain.Repositories.AutomationRuleRepository;
import kz.foodsave.adminplatform.domain.TriggerType;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class AutomationService {

    private final AutomationRuleRepository rules;
    private final AutomationExecutionRepository executions;
    private final AuditService audit;

    public AutomationService(AutomationRuleRepository rules, AutomationExecutionRepository executions,
                             AuditService audit) {
        this.rules = rules;
        this.executions = executions;
        this.audit = audit;
    }

    public AutomationRule create(String name, TriggerType trigger, ConditionOp op, BigDecimal value,
                                 ActionType action, String actionConfig, boolean active, UUID createdBy) {
        AutomationRule rule = new AutomationRule(name, trigger, op, value, action, actionConfig, active, createdBy);
        AutomationRule saved = rules.save(rule);
        audit.record("AUTOMATION_RULE_CREATE", "AUTOMATION_RULE", saved.getId().toString(),
                null, saved.summary(), null);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<AutomationRule> list() {
        return list(false);
    }

    @Transactional(readOnly = true)
    public List<AutomationRule> list(boolean includeDeleted) {
        return kz.foodsave.shared.domain.softdelete.SoftDeletes.visible(rules.findAll(), includeDeleted);
    }

    @Transactional(readOnly = true)
    public AutomationRule get(UUID id) {
        return rules.findById(id).orElseThrow(() -> new NotFoundException("AutomationRule", id.toString()));
    }

    public AutomationRule setActive(UUID id, boolean active) {
        AutomationRule r = get(id);
        if (r.isDeleted() && active) {
            throw new kz.foodsave.shared.domain.exception.ConflictException("RULE_DELETED", "Правило удалено");
        }
        r.setActive(active);
        audit.record("AUTOMATION_RULE_" + (active ? "ACTIVATE" : "PAUSE"),
                "AUTOMATION_RULE", id.toString(), null, null, null);
        return r;
    }

    public void delete(UUID id) {
        delete(id, null);
    }

    /** Мягкое удаление: правило выключается и остаётся в списке «удалённых» с причиной. */
    public void delete(UUID id, String reason) {
        AutomationRule r = get(id);
        if (r.isDeleted()) return;
        boolean wasActive = r.isActive();
        r.setActive(false);
        java.util.UUID actor = kz.foodsave.shared.security.SecurityUtils.currentKeycloakId()
                .map(java.util.UUID::fromString).orElse(null);
        r.markDeleted(actor, null, reason);
        rules.save(r);
        audit.change("AUTOMATION_RULE_DELETE", "AUTOMATION_RULE", id.toString(),
                java.util.Map.of("name", r.getName(), "rule", r.summary(), "active", wasActive),
                java.util.Map.of("name", r.getName(), "deleted", true), reason);
    }

    /** Dry-run: не выполняет действие, лишь возвращает читаемое summary + пишет dry-run execution. */
    public AutomationExecution dryRun(UUID id) {
        AutomationRule r = get(id);
        AutomationExecution ex = new AutomationExecution(r.getId(), "PREVIEW", null,
                "SUCCESS", "DRY-RUN: " + r.summary(), true);
        return executions.save(ex);
    }

    @Transactional(readOnly = true)
    public Page<AutomationExecution> executions(UUID ruleId, Pageable pageable) {
        return executions.findByRuleIdOrderByExecutedAtDesc(ruleId, pageable);
    }

    /** Записать факт срабатывания (вызывается движком при реальном триггере). */
    public AutomationExecution recordExecution(AutomationRule rule, String objectType, UUID objectId,
                                               boolean success, String detail) {
        rule.recordTrigger(java.time.Instant.now());
        return executions.save(new AutomationExecution(rule.getId(), objectType, objectId,
                success ? "SUCCESS" : "FAILED", detail, false));
    }
}
