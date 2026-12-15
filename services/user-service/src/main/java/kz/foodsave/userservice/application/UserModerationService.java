package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import kz.foodsave.userservice.domain.UserSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Блокировка покупателя администратором.
 *
 * <p>Брони проверяет order-service через gRPC {@code GetUser.booking_allowed},
 * поэтому блок ложится на те же поля, что и ограничения trust score:</p>
 * <ul>
 *   <li>с {@code until} — временная: {@code restrictedUntil = until}, снимается сама;</li>
 *   <li>без {@code until} — бессрочная: {@code active = false}, сессии отзываются.</li>
 * </ul>
 *
 * <p>Keycloak Admin API в user-service нет, поэтому вход в приложение блок не
 * закрывает — закрыты новые брони. Каждое действие пишется в users.audit_log.</p>
 */
@Service
public class UserModerationService {

    private static final Logger log = LoggerFactory.getLogger(UserModerationService.class);

    private final UserAccountRepository users;
    private final UserSessionRepository sessions;
    private final AuditLogRepository audit;

    public UserModerationService(UserAccountRepository users, UserSessionRepository sessions,
                                 AuditLogRepository audit) {
        this.users = users;
        this.sessions = sessions;
        this.audit = audit;
    }

    @Transactional
    public UserAccount block(UUID id, String reason, Instant until) {
        if (reason == null || reason.isBlank()) {
            throw new FoodSaveException("VALIDATION_ERROR", "reason is required");
        }
        if (until != null && !until.isAfter(Instant.now())) {
            throw new FoodSaveException("VALIDATION_ERROR", "until must be in the future");
        }
        UserAccount u = find(id);
        if (u.getDeletedAt() != null) {
            throw new ConflictException("USER_DELETED", "Account is deleted");
        }
        String before = state(u, null);
        if (until == null) {
            u.block();
            sessions.revokeAllByUserId(u.getKeycloakId(), Instant.now(), "admin_blocked");
        } else {
            u.blockUntil(until);
        }
        record("USER_BLOCK", u, before, state(u, reason.trim()));
        log.info("user {} blocked by admin until {}", u.getId(), until == null ? "forever" : until);
        return u;
    }

    @Transactional
    public UserAccount unblock(UUID id, String reason) {
        UserAccount u = find(id);
        if (u.getDeletedAt() != null) {
            throw new ConflictException("USER_DELETED", "Account is deleted");
        }
        String before = state(u, null);
        u.unblock();
        record("USER_UNBLOCK", u, before,
                state(u, reason == null || reason.isBlank() ? null : reason.trim()));
        log.info("user {} unblocked by admin", u.getId());
        return u;
    }

    /** Админка присылает внутренний id, но в заказах/тикетах лежит keycloak id — принимаем оба. */
    private UserAccount find(UUID id) {
        return users.findById(id)
                .or(() -> users.findByKeycloakId(id))
                .orElseThrow(() -> new NotFoundException("User", id.toString()));
    }

    private void record(String action, UserAccount u, String before, String after) {
        UUID actor = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String role = SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN" : "ADMIN";
        audit.save(new AuditLog(actor, role, action, "User", u.getId(),
                before, after, null, null, true));
    }

    static String state(UserAccount u, String reason) {
        StringBuilder sb = new StringBuilder("{\"active\":").append(u.isActive())
                .append(",\"restrictedUntil\":")
                .append(u.getRestrictedUntil() == null ? "null" : json(u.getRestrictedUntil().toString()));
        if (reason != null) sb.append(",\"reason\":").append(json(reason));
        return sb.append('}').toString();
    }

    static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }
}
