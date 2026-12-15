package kz.foodsave.adminplatform.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.adminplatform.application.automation.AutomationEngine;
import kz.foodsave.adminplatform.application.automation.AutomationEngine.Facts;
import kz.foodsave.adminplatform.config.AutomationTopology;
import kz.foodsave.adminplatform.domain.TriggerType;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * События платформы → движок автоматизаций. Сначала факт сохраняется (для условий
 * «за N дней» и проверки на истории), потом проверяются правила. Ошибка правила не роняет
 * обработку события: она пишется в журнал запусков.
 */
@Component
public class AutomationEventsListener {

    private static final Logger log = LoggerFactory.getLogger(AutomationEventsListener.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AutomationEngine engine;

    public AutomationEventsListener(AutomationEngine engine) {
        this.engine = engine;
    }

    @RabbitListener(queues = AutomationTopology.Q_ORDER_CANCELLED)
    public void onOrderCancelled(FoodSaveEvent<Object> e) {
        Map<String, Object> p = payload(e);
        String status = str(p.get("newStatus"));
        UUID order = uuid(p.get("orderId"));
        UUID partner = uuid(p.get("partnerId"));
        UUID customer = uuid(p.get("customerId"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("status", status);
        v.put("quantity", p.get("quantity"));
        v.put("boxTitle", str(p.get("boxTitle")));
        v.put("partnerName", str(p.get("partnerName")));
        String box = str(p.get("boxTitle"));
        if ("NO_SHOW".equals(status)) {
            Facts f = new Facts("ORDER", order, "Неявка · " + box, partner, customer, order, v);
            engine.remember(AutomationEngine.FACT_NO_SHOW, f, at(e));
            engine.onEvent(TriggerType.ORDER_NO_SHOW, f);
        } else if ("PARTNER_CANCELLED".equals(status)) {
            Facts f = new Facts("ORDER", order, str(p.get("partnerName")) + " · " + box, partner, customer, order, v);
            engine.remember(AutomationEngine.FACT_PARTNER_CANCEL, f, at(e));
            engine.onEvent(TriggerType.PARTNER_CANCELLED, f);
        }
    }

    @RabbitListener(queues = AutomationTopology.Q_ORDER_REVIEWED)
    public void onOrderReviewed(FoodSaveEvent<Object> e) {
        Map<String, Object> p = payload(e);
        UUID review = uuid(p.get("reviewId"));
        UUID partner = uuid(p.get("partnerId"));
        String text = str(p.get("text"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("rating", p.get("rating"));
        v.put("hasText", text.isBlank() ? 0 : 1);
        v.put("text", text.length() > 300 ? text.substring(0, 300) : text);
        v.put("boxTitle", str(p.get("boxTitle")));
        Facts f = new Facts("REVIEW", review != null ? review : uuid(p.get("orderId")),
                "Отзыв " + str(p.get("rating")) + "★ · " + str(p.get("boxTitle")), partner,
                uuid(p.get("customerId")), uuid(p.get("orderId")), v);
        engine.remember(AutomationEngine.FACT_REVIEW, f, at(e));
        engine.onEvent(TriggerType.NEW_REVIEW, f);
        // Средняя оценка заведения — то же событие, но объект правила — заведение.
        if (partner != null) {
            engine.onEvent(TriggerType.PARTNER_RATING, new Facts("PARTNER", partner, null, partner, null, null, v));
        }
    }

    @RabbitListener(queues = AutomationTopology.Q_TICKET_CREATED)
    public void onTicketCreated(FoodSaveEvent<Object> e) {
        Map<String, Object> p = payload(e);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("category", str(p.get("category")));
        v.put("subject", str(p.get("subject")));
        Facts f = new Facts("TICKET", uuid(p.get("ticketId")), "Обращение · " + str(p.get("subject")), null,
                uuid(p.get("userId")), uuid(p.get("orderId")), v);
        engine.remember(AutomationEngine.FACT_TICKET, f, at(e));
        engine.onEvent(TriggerType.TICKET_CREATED, f);
    }

    @RabbitListener(queues = AutomationTopology.Q_CUSTOMER_CHURN)
    public void onCustomerChurn(FoodSaveEvent<Object> e) {
        Map<String, Object> p = payload(e);
        UUID customer = uuid(p.get("customerId"));
        String trigger = str(p.get("trigger"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("daysSinceOrder", trigger.startsWith("DAY30") ? 30 : 7);
        v.put("stage", trigger);
        Facts f = new Facts("CUSTOMER", customer, "Покупатель " + (customer == null ? "" : customer.toString().substring(0, 8)),
                null, customer, null, v);
        engine.remember(AutomationEngine.FACT_CHURN, f, at(e));
        engine.onEvent(TriggerType.CUSTOMER_CHURN, f);
    }

    private static Map<String, Object> payload(FoodSaveEvent<Object> e) {
        try {
            Map<String, Object> p = JSON.convertValue(e.payload(), new TypeReference<Map<String, Object>>() {});
            return p == null ? Map.of() : p;
        } catch (Exception ex) {
            log.warn("automation: unreadable payload {}: {}", e.eventType(), ex.getMessage());
            return Map.of();
        }
    }

    private static Instant at(FoodSaveEvent<Object> e) {
        return e.occurredAt() == null ? Instant.now() : e.occurredAt();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static UUID uuid(Object o) {
        if (o == null) return null;
        try {
            return UUID.fromString(o.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
