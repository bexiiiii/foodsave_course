package kz.foodsave.supportservice.messaging;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.supportservice.application.TicketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;
import java.util.UUID;

/** Обращения от автоматизаций админки (admin.events, automation.ticket). */
@Configuration
public class AutomationTicketListener {

    private static final Logger log = LoggerFactory.getLogger(AutomationTicketListener.class);
    public static final String QUEUE = "support.automation.ticket";
    public static final String ROUTING = "automation.ticket";

    private final TicketService tickets;

    public AutomationTicketListener(TicketService tickets) {
        this.tickets = tickets;
    }

    @Bean public TopicExchange adminEventsForSupport() { return new TopicExchange(RabbitExchanges.ADMIN_EVENTS, true, false); }

    @Bean
    public Queue supportAutomationTicketQueue() {
        return QueueBuilder.durable(QUEUE).withArgument("x-dead-letter-exchange", RabbitExchanges.DLX_FOODSAVE).build();
    }

    @Bean
    public Binding supportAutomationTicketBinding(Queue supportAutomationTicketQueue, TopicExchange adminEventsForSupport) {
        return BindingBuilder.bind(supportAutomationTicketQueue).to(adminEventsForSupport).with(ROUTING);
    }

    @RabbitListener(queues = QUEUE)
    public void onTicket(FoodSaveEvent<Object> envelope) {
        if (!(envelope.payload() instanceof Map<?, ?> p)) return;
        UUID user = uuid(p.get("userId"));
        if (user == null) {
            log.warn("automation ticket without userId skipped");
            return;
        }
        tickets.createByAutomation(user, uuid(p.get("partnerId")), uuid(p.get("orderId")),
                str(p.get("subject")), str(p.get("message")));
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static UUID uuid(Object o) {
        try {
            return o == null || o.toString().isBlank() ? null : UUID.fromString(o.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
