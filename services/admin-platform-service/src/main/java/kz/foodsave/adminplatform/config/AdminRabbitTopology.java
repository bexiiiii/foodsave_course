package kz.foodsave.adminplatform.config;

import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AdminRabbitTopology {

    public static final String Q_AUDIT = "admin.audit.recorded";

    @Bean
    public TopicExchange adminEventsExchange() {
        return new TopicExchange(RabbitExchanges.ADMIN_EVENTS, true, false);
    }

    @Bean
    public Queue adminAuditQueue() {
        return DlqTopology.criticalQueue(Q_AUDIT);
    }

    @Bean
    public Queue adminAuditDlq() {
        return DlqTopology.dlqFor(Q_AUDIT);
    }

    @Bean
    public Binding adminAuditBinding(Queue adminAuditQueue, TopicExchange adminEventsExchange) {
        return BindingBuilder.bind(adminAuditQueue).to(adminEventsExchange)
                .with(RabbitExchanges.Routing.AUDIT_RECORDED);
    }

    @Bean
    public Binding adminAuditDlqBinding(Queue adminAuditDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(adminAuditDlq, dlxExchange, Q_AUDIT);
    }
}
