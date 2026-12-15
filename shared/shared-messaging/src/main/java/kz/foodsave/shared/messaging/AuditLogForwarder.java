package kz.foodsave.shared.messaging;

import jakarta.annotation.PostConstruct;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogForwarding;
import kz.foodsave.shared.security.audit.AuditSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Пересылает каждую новую строку локального audit_log в единый журнал админки
 * (audit.recorded → admin-platform). Публикация — после коммита: откатившееся
 * действие в журнал не попадает. Сбой шины действие не ломает.
 */
@Component
public class AuditLogForwarder {

    private static final Logger log = LoggerFactory.getLogger(AuditLogForwarder.class);

    private final PublishingAuditSink sink;
    private final String service;

    public AuditLogForwarder(PublishingAuditSink sink, @Value("${spring.application.name:unknown}") String service) {
        this.sink = sink;
        this.service = service;
    }

    @PostConstruct
    void install() {
        AuditLogForwarding.install(this::onPersist);
    }

    void onPersist(AuditLog a) {
        kz.foodsave.shared.security.audit.AuditMarker.mark();
        AuditSink.AuditEntry entry = new AuditSink.AuditEntry(
                a.getActorUserId() == null ? null : a.getActorUserId().toString(),
                a.getActorRole(), a.getAction(), a.getResourceType(),
                a.getResourceId() == null ? null : a.getResourceId().toString(),
                a.isSuccess(), null, a.getBeforeData(), a.getAfterData(), null,
                service, a.getId().toString(),
                a.getCreatedAt() == null ? null : a.getCreatedAt().toString());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(entry);
                }
            });
        } else {
            send(entry);
        }
    }

    private void send(AuditSink.AuditEntry entry) {
        try {
            sink.record(entry);
        } catch (RuntimeException e) {
            log.warn("audit forward failed for {} {}: {}", entry.action(), entry.resourceId(), e.getMessage());
        }
    }
}
