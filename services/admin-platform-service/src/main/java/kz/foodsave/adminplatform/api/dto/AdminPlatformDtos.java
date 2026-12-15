package kz.foodsave.adminplatform.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.adminplatform.domain.ActionType;
import kz.foodsave.adminplatform.domain.AdminRole;
import kz.foodsave.adminplatform.domain.AutomationExecution;
import kz.foodsave.adminplatform.domain.AutomationRule;
import kz.foodsave.adminplatform.domain.ConditionOp;
import kz.foodsave.adminplatform.domain.FraudSignal;
import kz.foodsave.adminplatform.domain.FraudStatus;
import kz.foodsave.adminplatform.domain.FraudThreshold;
import kz.foodsave.adminplatform.domain.TriggerType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public final class AdminPlatformDtos {

    private AdminPlatformDtos() {}

    // ---------- Roles ----------

    /**
     * Роль. system = встроенная (builtIn): её нельзя удалить и переименовать.
     * membersCount — сколько администраторов с этой ролью.
     */
    public record RoleResponse(UUID id, String name, boolean superAdmin, boolean builtIn,
                               Set<String> permissions, String description, boolean system,
                               long membersCount, Instant createdAt,
                               kz.foodsave.shared.domain.softdelete.SoftDeletes.DeletionView deletion) {}

    /**
     * Новая роль. permissions и copyFromRoleId необязательны: без них роль пустая;
     * с copyFromRoleId права копируются из той роли, а permissions (если переданы) их заменяют.
     */
    public record CreateRoleRequest(@NotBlank @Size(max = 64) String name,
                                    @Size(max = 500) String description,
                                    Set<String> permissions,
                                    UUID copyFromRoleId) {}

    public record UpdateRoleRequest(@NotBlank @Size(max = 64) String name,
                                    @Size(max = 500) String description) {}

    public record SetPermissionsRequest(@NotNull Set<String> permissions) {}

    /** userId — Keycloak id (JWT sub). email необязателен: у покупателя может быть только телефон. */
    public record AssignRoleRequest(@NotNull UUID userId, String email, @NotNull UUID roleId,
                                    @Size(max = 100) String firstName, @Size(max = 100) String lastName,
                                    @Size(max = 32) String phone) {}

    /**
     * Новый администратор с паролем. Пароль уходит только в Keycloak; toString не печатает его,
     * чтобы он не попал в лог при ошибке валидации.
     */
    public record CreateAdminRequest(@NotBlank @Size(max = 100) String firstName,
                                     @Size(max = 100) String lastName,
                                     @NotBlank @jakarta.validation.constraints.Email @Size(max = 255) String email,
                                     @Size(max = 32) String phone,
                                     @NotNull UUID roleId,
                                     @NotBlank @Size(min = 10, max = 128) String password) {
        @Override
        public String toString() {
            return "CreateAdminRequest[email=" + email + ", roleId=" + roleId + ", password=***]";
        }
    }

    public record AdminProfileRequest(@Size(max = 100) String firstName, @Size(max = 100) String lastName,
                                      @Size(max = 32) String phone) {}

    public record RestoreAdminRequest(@NotNull UUID roleId) {}

    public record ReasonRequest(@Size(max = 1000) String reason) {}

    public record ChangeRoleRequest(@NotNull UUID userId, @NotNull UUID roleId) {}

    // ---------- Automation ----------

    public record CreateRuleRequest(
            @NotBlank String name,
            @NotNull TriggerType triggerType,
            ConditionOp conditionOp,
            BigDecimal conditionValue,
            @NotNull ActionType actionType,
            String actionConfig,
            boolean active) {}

    public record RuleResponse(
            UUID id, String name, String triggerType, String conditionOp, BigDecimal conditionValue,
            String actionType, String actionConfig, boolean active, long triggerCount,
            Instant lastTriggeredAt, String summary, Instant createdAt,
            kz.foodsave.shared.domain.softdelete.SoftDeletes.DeletionView deletion) {

        public static RuleResponse from(AutomationRule r) {
            return new RuleResponse(r.getId(), r.getName(), r.getTriggerType().name(),
                    r.getConditionOp() == null ? null : r.getConditionOp().name(), r.getConditionValue(),
                    r.getActionType().name(), r.getActionConfig(), r.isActive(), r.getTriggerCount(),
                    r.getLastTriggeredAt(), r.summary(), r.getCreatedAt(),
                    kz.foodsave.shared.domain.softdelete.SoftDeletes.DeletionView.of(r.deletion()));
        }
    }

    public record ExecutionResponse(
            UUID id, UUID ruleId, String objectType, UUID objectId, String result,
            String detail, boolean dryRun, Instant executedAt) {

        public static ExecutionResponse from(AutomationExecution e) {
            return new ExecutionResponse(e.getId(), e.getRuleId(), e.getObjectType(), e.getObjectId(),
                    e.getResult(), e.getDetail(), e.isDryRun(), e.getExecutedAt());
        }
    }

    // ---------- Fraud ----------

    public record RaiseSignalRequest(
            @NotBlank String subjectType, @NotBlank String subjectId,
            @NotBlank String reason, int score, String detail) {}

    public record ResolveSignalRequest(@NotNull FraudStatus status, @NotBlank String comment) {}

    public record SignalResponse(
            UUID id, String subjectType, String subjectId, String reason, int score,
            String status, String detail, Instant createdAt, UUID resolvedBy, Instant resolvedAt) {

        public static SignalResponse from(FraudSignal s) {
            return new SignalResponse(s.getId(), s.getSubjectType(), s.getSubjectId(), s.getReason(),
                    s.getScore(), s.getStatus().name(), s.getDetail(), s.getCreatedAt(),
                    s.getResolvedBy(), s.getResolvedAt());
        }
    }

    public record ThresholdRequest(
            @NotBlank String ruleKey, @NotNull BigDecimal threshold, int windowDays, boolean enabled) {}

    public record ThresholdResponse(String ruleKey, BigDecimal threshold, int windowDays, boolean enabled) {
        public static ThresholdResponse from(FraudThreshold t) {
            return new ThresholdResponse(t.getRuleKey(), t.getThreshold(), t.getWindowDays(), t.isEnabled());
        }
    }

    public record LinkDeviceRequest(@NotBlank String deviceId, @NotNull UUID userId) {}

    public static RoleResponse roleResponse(AdminRole r, Set<String> perms) {
        return roleResponse(r, perms, 0);
    }

    public static RoleResponse roleResponse(AdminRole r, Set<String> perms, long membersCount) {
        return new RoleResponse(r.getId(), r.getName(), r.isSuperAdmin(), r.isBuiltIn(), perms,
                r.getDescription(), r.isBuiltIn(), membersCount, r.getCreatedAt(),
                kz.foodsave.shared.domain.softdelete.SoftDeletes.DeletionView.of(r.deletion()));
    }
}
