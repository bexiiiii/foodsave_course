package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "automation_executions", schema = "admin_platform")
public class AutomationExecution {

    @Id
    private UUID id;

    @Column(name = "rule_id", nullable = false)
    private UUID ruleId;

    @Column(name = "object_type", length = 32)
    private String objectType;

    @Column(name = "object_id")
    private UUID objectId;

    @Column(nullable = false, length = 12)
    private String result;   // SUCCESS, FAILED

    @Column(columnDefinition = "text")
    private String detail;

    @Column(name = "dry_run", nullable = false)
    private boolean dryRun = false;

    @Column(name = "executed_at", nullable = false)
    private Instant executedAt = Instant.now();

    @Column(name = "trigger_type", length = 48)
    private String triggerType;

    @Column(name = "action_type", length = 24)
    private String actionType;

    /** Человекочитаемый объект: «Кофейня Арбат», «Покупатель 3f2b6c1e». */
    @Column(name = "object_label", length = 255)
    private String objectLabel;

    /** EVENT — по событию, SCHEDULE — плановая проверка, MANUAL — «Запустить сейчас», PREVIEW — проверка. */
    @Column(nullable = false, length = 12)
    private String source = "EVENT";

    protected AutomationExecution() {}

    public AutomationExecution(UUID ruleId, String objectType, UUID objectId,
                              String result, String detail, boolean dryRun) {
        this.id = UUID.randomUUID();
        this.ruleId = ruleId;
        this.objectType = objectType;
        this.objectId = objectId;
        this.result = result;
        this.detail = detail;
        this.dryRun = dryRun;
        this.executedAt = Instant.now();
    }

    /** Запуск действия движком автоматизаций. result: SUCCESS, FAILED, SKIPPED. */
    public static AutomationExecution of(AutomationRule rule, String actionType, String objectType, UUID objectId,
                                         String objectLabel, String result, String detail, String source) {
        AutomationExecution e = new AutomationExecution(rule.getId(), objectType, objectId, result,
                detail, "PREVIEW".equals(source));
        e.triggerType = rule.getTriggerType().name();
        e.actionType = actionType;
        e.objectLabel = objectLabel == null || objectLabel.length() <= 255 ? objectLabel : objectLabel.substring(0, 255);
        e.source = source;
        return e;
    }

    public UUID getId() { return id; }
    public String getTriggerType() { return triggerType; }
    public String getActionType() { return actionType; }
    public String getObjectLabel() { return objectLabel; }
    public String getSource() { return source; }
    public UUID getRuleId() { return ruleId; }
    public String getObjectType() { return objectType; }
    public UUID getObjectId() { return objectId; }
    public String getResult() { return result; }
    public String getDetail() { return detail; }
    public boolean isDryRun() { return dryRun; }
    public Instant getExecutedAt() { return executedAt; }
}
