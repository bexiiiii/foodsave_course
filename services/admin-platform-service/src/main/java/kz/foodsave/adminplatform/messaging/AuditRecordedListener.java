package kz.foodsave.adminplatform.messaging;

import kz.foodsave.adminplatform.application.AuditService;
import kz.foodsave.adminplatform.config.AdminRabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Складывает audit.recorded в единый PlatformAudit. */
@Component
public class AuditRecordedListener {

    private static final Logger log = LoggerFactory.getLogger(AuditRecordedListener.class);

    private final AuditService audit;

    public AuditRecordedListener(AuditService audit) {
        this.audit = audit;
    }

    @RabbitListener(queues = AdminRabbitTopology.Q_AUDIT)
    public void onAudit(FoodSaveEvent<Object> envelope) {
        if (!(envelope.payload() instanceof Map<?, ?> p)) {
            log.warn("audit.recorded payload not a map");
            return;
        }
        audit.recordFromEvent(
                str(p.get("actorUserId")), str(p.get("actorRole")), str(p.get("action")),
                str(p.get("resourceType")), str(p.get("resourceId")),
                Boolean.parseBoolean(str(p.get("success"))), str(p.get("error")),
                str(p.get("beforeData")), str(p.get("afterData")), str(p.get("comment")),
                str(p.get("sourceService")), str(p.get("sourceId")), str(p.get("occurredAt")));
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
}
