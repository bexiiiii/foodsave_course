package kz.foodsave.analyticsservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.analyticsservice.domain.AdminInboxItem;
import kz.foodsave.analyticsservice.domain.AdminInboxRepository;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.partner.PartnerApprovedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Слушает RabbitMQ события и автоматически создаёт записи в admin_inbox.
 *
 * Source events:
 *   - partner.approved      → INFO (история, без quick action)
 *   - partner.registered    → PARTNER_PENDING_MODERATION (требует approval)
 *   - payment.failed        → SECURITY_ALERT (фрод-сигнал)
 *
 * В Phase 6 — добавится: payout.requested, dispute.opened, security.fraud.signal, sla.breach.
 */
@Component
public class AdminInboxListener {

    private static final Logger log = LoggerFactory.getLogger(AdminInboxListener.class);

    private final AdminInboxRepository inbox;
    private final ObjectMapper mapper;

    public AdminInboxListener(AdminInboxRepository inbox, ObjectMapper mapper) {
        this.inbox = inbox;
        this.mapper = mapper;
    }

    @RabbitListener(queues = "analytics.partner.approved")
    @Transactional
    public void onPartnerApproved(FoodSaveEvent<Object> envelope) {
        try {
            PartnerApprovedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<PartnerApprovedEvent>() {});
            // INFO-запись для history. Не требует action.
            AdminInboxItem item = new AdminInboxItem(
                    "PARTNER_APPROVED",
                    AdminInboxItem.Severity.INFO,
                    "Partner",
                    ev.partnerId() == null ? null : UUID.fromString(ev.partnerId()),
                    "Одобрено заведение: " + ev.name(),
                    "FoodSave ID: " + ev.foodsaveId(),
                    null
            );
            // Сразу помечаем как RESOLVED — это history, не actionable
            item.resolve(null, "auto-resolved (history entry)");
            inbox.save(item);
        } catch (Exception e) {
            log.warn("admin_inbox onPartnerApproved failed: {}", e.getMessage());
            throw e;
        }
    }

    /**
     * Событие платформы для команды (заявка заведения, возврат, обращение,
     * спор, антифрод, выплата, отмена заведением, низкая оценка, жалоба на
     * отзыв, сбой кассы). Его готовит notification-service — там же
     * выключатели типов — и кладёт сюда уже с русским заголовком.
     * Строка OPEN: по ней горит бейдж «Входящие».
     */
    @RabbitListener(queues = kz.foodsave.analyticsservice.config.RabbitTopology.ADMIN_INBOX_QUEUE)
    @Transactional
    public void onAdminInboxItem(FoodSaveEvent<Object> envelope) {
        java.util.Map<String, Object> p = mapper.convertValue(envelope.payload(),
                new TypeReference<java.util.Map<String, Object>>() {});
        if (p == null || p.get("eventType") == null || p.get("title") == null) {
            log.warn("admin_inbox item without eventType/title skipped: {}", p);
            return;
        }
        AdminInboxItem.Severity severity;
        try {
            severity = AdminInboxItem.Severity.valueOf(String.valueOf(p.get("severity")));
        } catch (Exception e) {
            severity = AdminInboxItem.Severity.INFO;
        }
        UUID resourceId = null;
        try {
            if (p.get("resourceId") != null) resourceId = UUID.fromString(String.valueOf(p.get("resourceId")));
        } catch (IllegalArgumentException ignored) { }
        String metadata = null;
        try {
            java.util.Map<String, Object> meta = new java.util.HashMap<>();
            if (p.get("metadata") instanceof java.util.Map<?, ?> m) m.forEach((k, v) -> meta.put(String.valueOf(k), v));
            if (p.get("type") != null) meta.put("type", p.get("type"));
            metadata = mapper.writeValueAsString(meta);
        } catch (Exception ignored) { }
        String title = String.valueOf(p.get("title"));
        inbox.save(new AdminInboxItem(
                String.valueOf(p.get("eventType")),
                severity,
                p.get("resourceType") == null ? null : String.valueOf(p.get("resourceType")),
                resourceId,
                title.length() > 255 ? title.substring(0, 255) : title,
                p.get("body") == null ? null : String.valueOf(p.get("body")),
                metadata));
    }

    /**
     * Listener для будущего partner.registered (вебхук от Keycloak SPI / partner-service).
     * Сейчас существует только partner.approved; partner.registered нужно добавить
     * в partner-service.register() (Phase 6).
     */
    // @RabbitListener(queues = "partner.registered")
    // public void onPartnerRegistered(...) { ... }
}
