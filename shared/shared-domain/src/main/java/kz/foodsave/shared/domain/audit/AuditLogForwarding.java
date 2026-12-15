package kz.foodsave.shared.domain.audit;

import jakarta.persistence.PostPersist;

import java.util.function.Consumer;

/**
 * Центральная точка: каждая сохранённая строка {@code <schema>.audit_log} любого сервиса
 * уходит ещё и в единый журнал админки (admin-platform, platform_audit).
 *
 * <p>Сам shared-domain шины не знает: получателя ставит shared-messaging
 * ({@code AuditLogForwarder}) при старте. Без него — локальная запись, как раньше.</p>
 */
public final class AuditLogForwarding {

    private static volatile Consumer<AuditLog> sink;

    private AuditLogForwarding() {}

    public static void install(Consumer<AuditLog> target) {
        sink = target;
    }

    static void forward(AuditLog log) {
        Consumer<AuditLog> s = sink;
        if (s == null) return;
        try {
            s.accept(log);
        } catch (RuntimeException ignored) {
            // Журнал админки — копия; сбой пересылки не должен ломать действие.
        }
    }

    /** JPA-слушатель на AuditLog. */
    public static class Listener {
        @PostPersist
        void afterInsert(AuditLog log) {
            forward(log);
        }
    }
}
