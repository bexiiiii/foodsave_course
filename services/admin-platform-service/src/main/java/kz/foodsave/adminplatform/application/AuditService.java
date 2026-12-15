package kz.foodsave.adminplatform.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.adminplatform.domain.AdminRole;
import kz.foodsave.adminplatform.domain.AdminUser;
import kz.foodsave.adminplatform.domain.PlatformAudit;
import kz.foodsave.adminplatform.domain.Repositories.AdminRoleRepository;
import kz.foodsave.adminplatform.domain.Repositories.AdminUserRepository;
import kz.foodsave.adminplatform.domain.Repositories.PlatformAuditRepository;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Единый журнал аудита админки (platform_audit). Сюда пишут:
 * <ul>
 *   <li>сам admin-platform — через {@link #record} / {@link #change};</li>
 *   <li>все остальные сервисы — каждая строка их audit_log приходит событием audit.recorded
 *       ({@code AuditLogForwarder} в shared-messaging) и ложится сюда через {@link #recordFromEvent}.</li>
 * </ul>
 * Кто сделал (имя и роль админки на момент действия) и тип действия вычисляются здесь,
 * один раз для всех источников. Записи неизменяемы.
 */
@Service
public class AuditService {

    public static final String CREATE = "CREATE";
    public static final String UPDATE = "UPDATE";
    public static final String DELETE = "DELETE";
    public static final String STATUS = "STATUS";
    public static final String ACCESS = "ACCESS";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern DELETE_RE = Pattern.compile("DELETE|REMOVE");
    private static final Pattern CREATE_RE = Pattern.compile("CREATE|REGISTER|_ADD|INVITE");
    private static final Pattern STATUS_RE = Pattern.compile(
            "STATUS|APPROVE|REJECT|BLOCK|SUSPEND|RESUME|ACTIVATE|PAUSE|CANCEL|COMPLETE|RESOLVE|RESTORE|FALSE_POSITIVE|REVIEWING|SETTLE|MARK_");
    private static final Pattern ACCESS_RE = Pattern.compile("LOGIN|PASSWORD|IMPERSONAT|SESSION|ROLE|PERMISSION");

    private final PlatformAuditRepository audit;
    private final AdminUserRepository users;
    private final AdminRoleRepository roles;

    public AuditService(PlatformAuditRepository audit, AdminUserRepository users, AdminRoleRepository roles) {
        this.audit = audit;
        this.users = users;
        this.roles = roles;
    }

    /** Действие текущего администратора; comment — причина. */
    @Transactional
    public void record(String action, String resourceType, String resourceId,
                       String before, String after, String comment) {
        UUID actor = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String role = SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN"
                : SecurityUtils.hasRole("ADMIN") ? "ADMIN" : "SYSTEM";
        save(new PlatformAudit(actor, role, action, resourceType, resourceId, before, after, comment), true);
    }

    /** То же, но было/стало — поля объекта; в журнале они станут JSON для построчного диффа. */
    @Transactional
    public void change(String action, String resourceType, String resourceId,
                       Map<String, ?> before, Map<String, ?> after, String reason) {
        record(action, resourceType, resourceId, json(before), json(after), reason);
    }

    /**
     * Копия строки audit_log другого сервиса (событие audit.recorded). Повтор той же строки
     * (source_service + source_id) отбрасывается. Причина берётся из поля reason в afterData.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFromEvent(String actorUserId, String actorRole, String action,
                                String resourceType, String resourceId, boolean success, String error,
                                String before, String after, String comment,
                                String sourceService, String sourceId, String occurredAt) {
        if (sourceId != null && sourceService != null
                && audit.existsBySourceServiceAndSourceId(sourceService, sourceId)) {
            return;
        }
        UUID actor = parseUuid(actorUserId);
        String reason = comment != null ? comment : reasonOf(after);
        if (!success) reason = "ERROR: " + (error == null ? "" : error);
        PlatformAudit row = new PlatformAudit(actor, actorRole == null ? "SYSTEM" : actorRole,
                action == null ? "UNKNOWN" : action,
                resourceType == null ? "" : resourceType, resourceId, before, after, reason)
                .withSource(sourceService, sourceId, parseInstant(occurredAt));
        save(row, success);
    }

    /** Старый вызов (без было/стало). */
    @Transactional
    public void recordFromEvent(String actorUserId, String actorRole, String action,
                                String resourceType, String resourceId, boolean success, String error) {
        recordFromEvent(actorUserId, actorRole, action, resourceType, resourceId, success, error,
                null, null, null, null, null, null);
    }

    private void save(PlatformAudit row, boolean success) {
        kz.foodsave.shared.security.audit.AuditMarker.mark();
        if (row.getActorId() != null) {
            AdminUser u = users.findById(row.getActorId()).orElse(null);
            String roleName = null;
            if (u != null && u.getRoleId() != null) {
                roleName = roles.findById(u.getRoleId()).map(AdminRole::getName).orElse(null);
            }
            row.withActor(u == null ? null : u.displayName(),
                    roleName != null ? roleName : row.getActorRole());
        }
        audit.save(row.withKind(kindOf(row.getAction())).withOutcome(success));
    }

    /** Код действия → тип для фильтра: DELETE, CREATE, STATUS, ACCESS, иначе UPDATE. */
    public static String kindOf(String action) {
        String a = action == null ? "" : action.toUpperCase();
        if (DELETE_RE.matcher(a).find()) return DELETE;
        if (CREATE_RE.matcher(a).find()) return CREATE;
        if (STATUS_RE.matcher(a).find()) return STATUS;
        if (ACCESS_RE.matcher(a).find()) return ACCESS;
        return UPDATE;
    }

    /** Поля → JSON-объект (null → null). Пароли сюда не передаются никогда. */
    public static String json(Map<String, ?> fields) {
        if (fields == null) return null;
        try {
            return JSON.writeValueAsString(new LinkedHashMap<>(fields));
        } catch (Exception e) {
            return String.valueOf(fields);
        }
    }

    private static String reasonOf(String after) {
        if (after == null || after.isBlank() || after.charAt(0) != '{') return null;
        try {
            JsonNode n = JSON.readTree(after);
            for (String k : new String[]{"reason", "comment", "deleteReason"}) {
                if (n.hasNonNull(k) && !n.get(k).asText().isBlank()) return n.get(k).asText();
            }
        } catch (Exception ignored) {
            // Не JSON — причины нет.
        }
        return null;
    }

    private static UUID parseUuid(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant parseInstant(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Instant.parse(s);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
