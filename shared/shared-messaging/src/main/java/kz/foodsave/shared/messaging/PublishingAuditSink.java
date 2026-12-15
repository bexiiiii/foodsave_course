package kz.foodsave.shared.messaging;

import kz.foodsave.shared.security.audit.AuditSink;
import org.springframework.stereotype.Component;

/**
 * Реальный AuditSink: публикует audit.recorded на admin.events.
 * Подключается автоматически в любом сервисе с shared-messaging (переопределяет no-op).
 * Потребитель — admin-platform-service (единый Audit Log).
 */
@Component
public class PublishingAuditSink implements AuditSink {

    private final EventPublisher publisher;

    public PublishingAuditSink(EventPublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    public void record(AuditEntry entry) {
        kz.foodsave.shared.security.audit.AuditMarker.mark();
        publisher.publish(RabbitExchanges.ADMIN_EVENTS, RabbitExchanges.Routing.AUDIT_RECORDED,
                entry, "AUDIT_RECORDED");
    }
}
