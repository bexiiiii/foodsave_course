package kz.foodsave.menuservice.config;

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

    // Items queue с DLQ
    @Bean
    public Queue posMenuItemSyncedQueue() {
        return DlqTopology.criticalQueue(RabbitExchanges.Queues.POS_MENU_ITEM_SYNCED);
    }

    @Bean
    public Queue posMenuItemSyncedDlq() {
        return DlqTopology.dlqFor(RabbitExchanges.Queues.POS_MENU_ITEM_SYNCED);
    }

    @Bean
    public Binding posMenuItemSyncedBinding(Queue posMenuItemSyncedQueue, TopicExchange posEventsExchange) {
        return BindingBuilder.bind(posMenuItemSyncedQueue).to(posEventsExchange)
                .with(RabbitExchanges.Routing.POS_MENU_ITEM_SYNCED);
    }

    @Bean
    public Binding posMenuItemSyncedDlqBinding(Queue posMenuItemSyncedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(posMenuItemSyncedDlq, dlxExchange,
                RabbitExchanges.Queues.POS_MENU_ITEM_SYNCED);
    }

    // Categories queue с DLQ
    @Bean
    public Queue posCategorySyncedQueue() {
        return DlqTopology.criticalQueue(RabbitExchanges.Queues.POS_CATEGORY_SYNCED);
    }

    @Bean
    public Queue posCategorySyncedDlq() {
        return DlqTopology.dlqFor(RabbitExchanges.Queues.POS_CATEGORY_SYNCED);
    }

    @Bean
    public Binding posCategorySyncedBinding(Queue posCategorySyncedQueue, TopicExchange posEventsExchange) {
        return BindingBuilder.bind(posCategorySyncedQueue).to(posEventsExchange)
                .with(RabbitExchanges.Routing.POS_CATEGORY_SYNCED);
    }

    @Bean
    public Binding posCategorySyncedDlqBinding(Queue posCategorySyncedDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(posCategorySyncedDlq, dlxExchange,
                RabbitExchanges.Queues.POS_CATEGORY_SYNCED);
    }
}
