package kz.foodsave.adminplatform.application.automation;

import kz.foodsave.adminplatform.domain.AutomationEngineRepositories.AutomationRuleStateRepository;
import kz.foodsave.adminplatform.domain.AutomationRule;
import kz.foodsave.adminplatform.domain.AutomationRuleState;
import kz.foodsave.adminplatform.domain.Repositories.AutomationRuleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Плановые правила (заведение без заказов N дней, боксы не проданы к вечеру):
 * раз в день, как только по Алматы наступило время из params.time.
 */
@Component
public class AutomationScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutomationScheduler.class);

    private final AutomationRuleRepository rules;
    private final AutomationRuleStateRepository states;
    private final AutomationEngine engine;

    public AutomationScheduler(AutomationRuleRepository rules, AutomationRuleStateRepository states, AutomationEngine engine) {
        this.rules = rules;
        this.states = states;
        this.engine = engine;
    }

    @Scheduled(fixedDelayString = "${foodsave.admin-platform.automation.poll-ms:60000}", initialDelay = 60_000)
    public void tick() {
        LocalDate today = LocalDate.now(AutomationEngine.KZ);
        LocalTime now = LocalTime.now(AutomationEngine.KZ);
        for (AutomationRule r : rules.findByActiveTrue()) {
            if (r.isDeleted() || !r.getTriggerType().scheduled()) continue;
            RuleConfig cfg = RuleConfig.parse(r.getActionConfig());
            if (now.isBefore(time(cfg, r))) continue;
            AutomationRuleState st = states.findById(r.getId()).orElseGet(() -> new AutomationRuleState(r.getId()));
            if (today.equals(st.getLastRunDay())) continue;
            // Сначала отметка: упавшая проверка не должна повторяться каждую минуту.
            st.ran(Instant.now(), today);
            states.save(st);
            try {
                var res = engine.runScheduled(r, "SCHEDULE", false);
                log.info("automation rule {} scheduled: checked={} matched={} executed={} failed={}",
                        r.getId(), res.checked(), res.matched(), res.executed(), res.failed());
            } catch (Exception e) {
                log.warn("automation rule {} scheduled run failed: {}", r.getId(), e.getMessage());
            }
        }
    }

    static LocalTime time(RuleConfig cfg, AutomationRule r) {
        String def = r.getTriggerType() == kz.foodsave.adminplatform.domain.TriggerType.BOX_UNSOLD ? "19:00" : "10:00";
        try {
            return LocalTime.parse(cfg.strParam("time", def));
        } catch (Exception e) {
            return LocalTime.parse(def);
        }
    }
}
