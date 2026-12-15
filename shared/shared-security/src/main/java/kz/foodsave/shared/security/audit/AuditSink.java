package kz.foodsave.shared.security.audit;

/** Приёмник аудит-записей. Реальная реализация публикует событие audit.recorded. */
public interface AuditSink {
    void record(AuditEntry entry);

    /**
     * Запись единого журнала. beforeData/afterData — JSON-объекты полей «было/стало»
     * (или null), comment — причина действия, sourceService/sourceId — откуда пришла
     * копия (сервис и id строки в его audit_log; по ним admin-platform отбрасывает повторы).
     */
    record AuditEntry(
            String actorUserId,
            String actorRole,
            String action,
            String resourceType,
            String resourceId,
            boolean success,
            String error,
            String beforeData,
            String afterData,
            String comment,
            String sourceService,
            String sourceId,
            String occurredAt) {

        public AuditEntry(String actorUserId, String actorRole, String action, String resourceType,
                          String resourceId, boolean success, String error) {
            this(actorUserId, actorRole, action, resourceType, resourceId, success, error,
                    null, null, null, null, null, null);
        }
    }
}
