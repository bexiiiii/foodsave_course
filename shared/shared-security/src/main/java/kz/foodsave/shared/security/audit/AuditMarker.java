package kz.foodsave.shared.security.audit;

/**
 * Флаг «в этом запросе уже записан явный аудит». Его ставят все места, которые пишут
 * журнал сами (сервисные audit_log, @Audited, AuditSink), а {@link HttpAuditFilter}
 * по нему не дублирует запись общей строкой «запрос».
 */
public final class AuditMarker {

    private static final ThreadLocal<Boolean> MARK = new ThreadLocal<>();

    private AuditMarker() {}

    public static void mark() {
        MARK.set(Boolean.TRUE);
    }

    static boolean marked() {
        return Boolean.TRUE.equals(MARK.get());
    }

    static void clear() {
        MARK.remove();
    }
}
