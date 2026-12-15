package kz.foodsave.shared.domain.event;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record FoodSaveEvent<T>(
        String eventId,
        String eventType,
        String version,
        Instant occurredAt,
        T payload
) {
    public static <T> FoodSaveEvent<T> of(String eventType, T payload) {
        return new FoodSaveEvent<>(
                UUID.randomUUID().toString(),
                eventType,
                "1.0",
                Instant.now(),
                payload
        );
    }
}
