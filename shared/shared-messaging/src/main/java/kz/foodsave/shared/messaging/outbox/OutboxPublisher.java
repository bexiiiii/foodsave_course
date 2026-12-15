package kz.foodsave.shared.messaging.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Сохраняет outbox-запись в БД в той же транзакции, что и бизнес-изменение.
 * Реальная отправка в Rabbit — отдельный poller (см. OutboxRelay).
 *
 * Использование (вместо EventPublisher.publish):
 *   outboxPublisher.enqueue(exchange, routingKey, payload, eventType);
 */
@Component
public class OutboxPublisher {

    private final OutboxRepository repo;
    private final ObjectMapper mapper;

    public OutboxPublisher(OutboxRepository repo, ObjectMapper mapper) {
        this.repo = repo;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEntry enqueue(String exchange, String routingKey, Object payload, String eventType) {
        FoodSaveEvent<Object> envelope = FoodSaveEvent.of(eventType, payload);
        try {
            String json = mapper.writeValueAsString(envelope);
            return repo.save(new OutboxEntry(exchange, routingKey, eventType, json));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Outbox payload serialization failed: " + e.getMessage(), e);
        }
    }
}
