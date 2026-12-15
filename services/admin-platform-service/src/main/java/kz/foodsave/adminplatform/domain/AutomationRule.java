package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import kz.foodsave.shared.domain.softdelete.SoftDeletable;
import kz.foodsave.shared.domain.softdelete.SoftDeletion;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "automation_rules", schema = "admin_platform")
public class AutomationRule implements SoftDeletable {

    @Id
    private UUID id;

    @Column(nullable = false, length = 255)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 48)
    private TriggerType triggerType;

    @Enumerated(EnumType.STRING)
    @Column(name = "condition_op", length = 4)
    private ConditionOp conditionOp;

    @Column(name = "condition_value", precision = 12, scale = 2)
    private BigDecimal conditionValue;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 24)
    private ActionType actionType;

    @Column(name = "action_config", columnDefinition = "text")
    private String actionConfig;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "trigger_count", nullable = false)
    private long triggerCount = 0;

    @Column(name = "last_triggered_at")
    private Instant lastTriggeredAt;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();


    @Embedded
    private SoftDeletion deletion = new SoftDeletion();

    protected AutomationRule() {}

    public AutomationRule(String name, TriggerType triggerType, ConditionOp conditionOp,
                          BigDecimal conditionValue, ActionType actionType, String actionConfig,
                          boolean active, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.triggerType = triggerType;
        this.conditionOp = conditionOp;
        this.conditionValue = conditionValue;
        this.actionType = actionType;
        this.actionConfig = actionConfig;
        this.active = active;
        this.createdBy = createdBy;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    /** Правка правила в конструкторе: триггер, первое условие, первое действие и полный config. */
    public void reconfigure(String name, TriggerType triggerType, ConditionOp conditionOp, BigDecimal conditionValue,
                            ActionType actionType, String actionConfig) {
        this.name = name;
        this.triggerType = triggerType;
        this.conditionOp = conditionOp;
        this.conditionValue = conditionValue;
        this.actionType = actionType;
        this.actionConfig = actionConfig;
        touch();
    }
    public void setActive(boolean active) { this.active = active; touch(); }

    public void recordTrigger(Instant when) {
        this.triggerCount++;
        this.lastTriggeredAt = when;
        touch();
    }

    /** Описание правила «если — то» для превью. */
    public String summary() {
        String cond = (conditionOp == null || conditionValue == null)
                ? "" : " " + conditionOp + " " + conditionValue.toPlainString();
        return "Если " + triggerType + cond + ", то " + actionType;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; touch(); }
    public TriggerType getTriggerType() { return triggerType; }
    public ConditionOp getConditionOp() { return conditionOp; }
    public BigDecimal getConditionValue() { return conditionValue; }
    public ActionType getActionType() { return actionType; }
    public String getActionConfig() { return actionConfig; }
    public boolean isActive() { return active; }
    public long getTriggerCount() { return triggerCount; }
    public Instant getLastTriggeredAt() { return lastTriggeredAt; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    /** Hibernate отдаёт null вместо пустого @Embedded — подменяем пустой отметкой. */
    @Override
    public SoftDeletion deletion() {
        if (deletion == null) deletion = new SoftDeletion();
        return deletion;
    }
}
