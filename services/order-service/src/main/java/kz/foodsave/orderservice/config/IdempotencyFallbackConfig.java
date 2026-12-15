package kz.foodsave.orderservice.config;

import kz.foodsave.shared.security.idempotency.IdempotencyService;
import kz.foodsave.shared.security.idempotency.IdempotentResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Optional;

@Configuration
public class IdempotencyFallbackConfig {

    @Bean
    @ConditionalOnMissingBean(IdempotencyService.class)
    public IdempotencyService noopIdempotencyService() {
        return new IdempotencyService() {
            @Override
            public Optional<IdempotentResponse> findByKey(String key, String actorId, String endpoint) {
                return Optional.empty();
            }

            @Override
            public void save(String key, String actorId, String endpoint, String requestHash,
                             String responseBody, Duration ttl) {
            }
        };
    }
}
