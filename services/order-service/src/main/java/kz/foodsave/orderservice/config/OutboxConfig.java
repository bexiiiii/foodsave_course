package kz.foodsave.orderservice.config;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;

/**
 * Подключаем outbox-сущности и репозитории из shared-messaging.
 * Таблица должна существовать в schema=orders (см. changelog).
 */
@Configuration
@EntityScan(basePackages = {
        "kz.foodsave.orderservice.domain",
        "kz.foodsave.shared.messaging.outbox"
})
public class OutboxConfig {
}
