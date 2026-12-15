package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Последний плановый запуск правила: плановые правила проверяются раз в день. */
@Entity
@Table(name = "automation_rule_state", schema = "admin_platform")
public class AutomationRuleState {

    @Id
    @Column(name = "rule_id")
    private UUID ruleId;

    @Column(name = "last_run_at")
    private Instant lastRunAt;

    @Column(name = "last_run_day")
    private LocalDate lastRunDay;

    protected AutomationRuleState() {}

    public AutomationRuleState(UUID ruleId) {
        this.ruleId = ruleId;
    }

    public void ran(Instant at, LocalDate day) {
        this.lastRunAt = at;
        this.lastRunDay = day;
    }

    public UUID getRuleId() { return ruleId; }
    public Instant getLastRunAt() { return lastRunAt; }
    public LocalDate getLastRunDay() { return lastRunDay; }
}
