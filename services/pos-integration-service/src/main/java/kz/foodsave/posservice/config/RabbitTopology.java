package kz.foodsave.posservice.config;

import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitTopology {

    @Bean
    public TopicExchange posEventsExchange() {
        return new TopicExchange(RabbitExchanges.POS_EVENTS, true, false);
    }

    /**
     * Очередь объявляют оба сервиса, поэтому аргументы должны совпадать с
     * menu-service: там она заведена с dead-letter. Разные аргументы роняют
     * слушателя потребителя с PRECONDITION_FAILED, и меню из кассы не доезжает.
     */
    @Bean
    public Queue posMenuItemSyncedQueue() {
        return DlqTopology.criticalQueue(RabbitExchanges.Queues.POS_MENU_ITEM_SYNCED);
    }

    @Bean
    public Binding posMenuItemSyncedBinding(Queue posMenuItemSyncedQueue, TopicExchange posEventsExchange) {
        return BindingBuilder.bind(posMenuItemSyncedQueue).to(posEventsExchange)
                .with(RabbitExchanges.Routing.POS_MENU_ITEM_SYNCED);
    }
}
