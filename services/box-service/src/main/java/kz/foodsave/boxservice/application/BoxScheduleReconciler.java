package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.BoxScheduleRule;
import kz.foodsave.boxservice.domain.BoxScheduleRuleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Материализует «созревшие» правила расписания в боксы. Запускается раз в минуту.
 * Сама фиксация — в BoxScheduleService.executeRule (отдельный bean → собственная транзакция;
 * self-invocation внутри reconciler не дала бы транзакцию).
 */
@Component
public class BoxScheduleReconciler {

    private static final Logger log = LoggerFactory.getLogger(BoxScheduleReconciler.class);

    private final BoxScheduleRuleRepository rules;
    private final BoxScheduleService schedule;

    public BoxScheduleReconciler(BoxScheduleRuleRepository rules, BoxScheduleService schedule) {
        this.rules = rules;
        this.schedule = schedule;
    }

    @Scheduled(fixedDelayString = "${foodsave.box.schedule.poll-ms:60000}")
    public void tick() {
        Instant now = Instant.now();
        List<BoxScheduleRule> due = rules.findByActiveTrueAndNextRunAtLessThanEqual(now);
        for (BoxScheduleRule rule : due) {
            try {
                schedule.executeRule(rule.getId());
            } catch (Exception e) {
                log.warn("schedule rule {} failed: {}", rule.getId(), e.getMessage());
            }
        }
    }
}
