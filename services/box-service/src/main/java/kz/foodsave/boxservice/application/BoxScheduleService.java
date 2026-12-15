package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.BoxScheduleRule;
import kz.foodsave.boxservice.domain.BoxScheduleRuleRepository;
import kz.foodsave.boxservice.domain.BoxScheduleRun;
import kz.foodsave.boxservice.domain.BoxScheduleRunRepository;
import kz.foodsave.boxservice.domain.BoxTemplate;
import kz.foodsave.boxservice.domain.BoxTemplateRepository;
import kz.foodsave.boxservice.domain.Cadence;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class BoxScheduleService {

    private static final Logger log = LoggerFactory.getLogger(BoxScheduleService.class);

    private final BoxScheduleRuleRepository rules;
    private final BoxScheduleRunRepository runs;
    private final BoxTemplateRepository templates;
    private final ScheduledBoxFactory boxFactory;

    public BoxScheduleService(BoxScheduleRuleRepository rules, BoxScheduleRunRepository runs,
                              BoxTemplateRepository templates, ScheduledBoxFactory boxFactory) {
        this.rules = rules;
        this.runs = runs;
        this.templates = templates;
        this.boxFactory = boxFactory;
    }

    /**
     * Исполнить одно созревшее правило в собственной транзакции (вызывается из reconciler).
     * Создание бокса — в REQUIRES_NEW (boxFactory), чтобы сбой не помечал эту транзакцию
     * rollback-only. Идемпотентность слота — через unique (rule_id, ran_at).
     */
    @Transactional
    public void executeRule(UUID ruleId) {
        BoxScheduleRule rule = rules.findById(ruleId).orElse(null);
        if (rule == null || !rule.isActive() || rule.getNextRunAt() == null) return;
        Instant slot = rule.getNextRunAt();
        if (slot.isAfter(Instant.now())) return; // ещё не созрело

        UUID createdBoxId = null;
        String error = null;
        BoxScheduleRun.Status status = BoxScheduleRun.Status.SUCCESS;
        try {
            createdBoxId = boxFactory.createForRule(rule, slot).getId();
        } catch (Exception e) {
            status = BoxScheduleRun.Status.FAILED;
            error = e.getMessage();
            log.warn("schedule rule {} create-box failed: {}", ruleId, error);
        }
        try {
            runs.save(new BoxScheduleRun(rule.getId(), rule.getPartnerId(), slot, createdBoxId, status, error));
        } catch (DataIntegrityViolationException dup) {
            log.debug("schedule run slot already recorded for rule {} @ {}", ruleId, slot);
        }
        rule.markRan(slot);
    }

    public BoxScheduleRule create(UUID partnerId, UUID templateId, String name, Cadence cadence,
                                  int weekdaysMask, Integer intervalDays, LocalTime runTime, int quantity,
                                  LocalDate startDate, LocalDate endDate, boolean active) {
        BoxTemplate t = templates.findById(templateId)
                .orElseThrow(() -> new NotFoundException("BoxTemplate", templateId.toString()));
        if (!t.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Template belongs to another partner");
        }
        if (cadence == Cadence.WEEKDAYS && weekdaysMask == 0) {
            throw new FoodSaveException("BAD_REQUEST", "weekdaysMask required for WEEKDAYS cadence");
        }
        if (cadence == Cadence.INTERVAL && (intervalDays == null || intervalDays <= 0)) {
            throw new FoodSaveException("BAD_REQUEST", "intervalDays required for INTERVAL cadence");
        }
        BoxScheduleRule rule = new BoxScheduleRule(partnerId, templateId, name, cadence, weekdaysMask,
                intervalDays, runTime, quantity, startDate, endDate, active);
        return rules.save(rule);
    }

    @Transactional(readOnly = true)
    public List<BoxScheduleRule> list(UUID partnerId) {
        return rules.findByPartnerIdOrderByCreatedAtDesc(partnerId);
    }

    @Transactional(readOnly = true)
    public BoxScheduleRule get(UUID partnerId, UUID id) {
        return ownedBy(partnerId, id);
    }

    public BoxScheduleRule setActive(UUID partnerId, UUID id, boolean active) {
        BoxScheduleRule r = ownedBy(partnerId, id);
        r.setActive(active);
        return r;
    }

    public BoxScheduleRule updateQuantity(UUID partnerId, UUID id, int quantity) {
        BoxScheduleRule r = ownedBy(partnerId, id);
        r.setQuantity(quantity);
        return r;
    }

    public void delete(UUID partnerId, UUID id) {
        rules.delete(ownedBy(partnerId, id));
    }

    @Transactional(readOnly = true)
    public Page<BoxScheduleRun> runs(UUID partnerId, UUID ruleId, Pageable pageable) {
        if (ruleId != null) {
            ownedBy(partnerId, ruleId);
            return runs.findByRuleIdOrderByRanAtDesc(ruleId, pageable);
        }
        return runs.findByPartnerIdOrderByRanAtDesc(partnerId, pageable);
    }

    private BoxScheduleRule ownedBy(UUID partnerId, UUID id) {
        BoxScheduleRule r = rules.findById(id)
                .orElseThrow(() -> new NotFoundException("BoxScheduleRule", id.toString()));
        if (!r.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Rule belongs to another partner");
        }
        return r;
    }
}
