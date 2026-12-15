package kz.foodsave.shared.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Базовая DLX/DLQ-топология. Каждый сервис, у которого есть критичные consumer-очереди,
 * должен явно объявлять main queue с args:
 *   x-dead-letter-exchange = dlx.foodsave
 *   x-dead-letter-routing-key = <main_queue_name>.dlq
 *
 * См. {@link #criticalQueue(String)} — фабрика, которая возвращает QueueBuilder с правильными
 * заголовками. Retry-логика (1s/5s/30s) реализуется на уровне consumer через RetryTemplate
 * либо через delayed-message exchange (для prod рекомендуется rabbitmq_delayed_message_exchange).
 */
@Configuration
public class DlqTopology {

    public static final String DLX_NAME = RabbitExchanges.DLX_FOODSAVE;

    @Bean
    public TopicExchange dlxExchange() {
        return new TopicExchange(DLX_NAME, true, false);
    }

    /**
     * Создаёт main queue с x-dead-letter-* и парную DLQ + binding.
     */
    public static Queue criticalQueue(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", DLX_NAME)
                .withArgument("x-dead-letter-routing-key", name + ".dlq")
                .build();
    }

    public static Queue dlqFor(String mainQueueName) {
        return QueueBuilder.durable(mainQueueName + ".dlq").build();
    }

    public static Binding dlqBinding(Queue dlq, TopicExchange dlx, String mainQueueName) {
        return BindingBuilder.bind(dlq).to(dlx).with(mainQueueName + ".dlq");
    }
}
