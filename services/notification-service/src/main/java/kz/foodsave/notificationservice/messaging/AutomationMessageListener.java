package kz.foodsave.notificationservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Сообщения автоматизаций админки (admin.events, automation.message): пуш и строка во
 * входящих покупателю (audience=CUSTOMER) или всей команде заведения в FoodSave Partner
 * (audience=PARTNER). Текст уже готов — шаблоны не нужны.
 */
@Configuration
public class AutomationMessageListener {

    private static final Logger log = LoggerFactory.getLogger(AutomationMessageListener.class);
    public static final String QUEUE = "notification.automation.message";
    public static final String ROUTING = "automation.message";
    private static final String TEMPLATE = "AUTOMATION";

    private final NotificationService notifications;
    private final NeighbourClients neighbours;
    private final ObjectMapper mapper;

    public AutomationMessageListener(NotificationService notifications, NeighbourClients neighbours, ObjectMapper mapper) {
        this.notifications = notifications;
        this.neighbours = neighbours;
        this.mapper = mapper;
    }

    @Bean public TopicExchange adminEventsForAutomationMessages() { return new TopicExchange(RabbitExchanges.ADMIN_EVENTS, true, false); }
    @Bean public Queue automationMessageQueue() { return DlqTopology.criticalQueue(QUEUE); }
    @Bean public Queue automationMessageDlq() { return DlqTopology.dlqFor(QUEUE); }

    @Bean
    public Binding automationMessageBinding(Queue automationMessageQueue, TopicExchange adminEventsForAutomationMessages) {
        return BindingBuilder.bind(automationMessageQueue).to(adminEventsForAutomationMessages).with(ROUTING);
    }

    @Bean
    public Binding automationMessageDlqBinding(Queue automationMessageDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(automationMessageDlq, dlxExchange, QUEUE);
    }

    @RabbitListener(queues = QUEUE)
    public void onMessage(FoodSaveEvent<Object> envelope) {
        Map<String, Object> p = mapper.convertValue(envelope.payload(), new TypeReference<Map<String, Object>>() {});
        if (p == null) return;
        String title = str(p.get("title"));
        String text = str(p.get("text"));
        if ("PARTNER".equals(p.get("audience"))) {
            String partnerId = str(p.get("partnerId"));
            if (partnerId.isBlank()) return;
            List<UUID> members = neighbours.partnerMembers(partnerId);
            if (members.isEmpty()) log.warn("automation message partner={}: no members", partnerId);
            else notifications.bulkPush(members, TEMPLATE, title, text, "PARTNER_PRO");
            return;
        }
        String user = str(p.get("userId"));
        if (user.isBlank()) return;
        notifications.bulkPush(List.of(UUID.fromString(user)), TEMPLATE, title, text, "CUSTOMER");
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }
}
