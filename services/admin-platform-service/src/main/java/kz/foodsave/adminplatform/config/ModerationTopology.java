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
public class ModerationTopology {

    public static final String Q_DISPUTE = "admin.moderation.dispute";

    @Bean
    public TopicExchange supportEventsForModeration() {
        return new TopicExchange(RabbitExchanges.SUPPORT_EVENTS, true, false);
    }

    @Bean
    public Queue moderationDisputeQueue() {
        return DlqTopology.criticalQueue(Q_DISPUTE);
    }

    @Bean
    public Queue moderationDisputeDlq() {
        return DlqTopology.dlqFor(Q_DISPUTE);
    }

    @Bean
    public Binding moderationDisputeBinding(Queue moderationDisputeQueue, TopicExchange supportEventsForModeration) {
        return BindingBuilder.bind(moderationDisputeQueue).to(supportEventsForModeration)
                .with(RabbitExchanges.Routing.DISPUTE_OPENED);
    }

    @Bean
    public Binding moderationDisputeDlqBinding(Queue moderationDisputeDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(moderationDisputeDlq, dlxExchange, Q_DISPUTE);
    }
}
