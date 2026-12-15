package kz.foodsave.shared.security.idempotency;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Раньше реализации были @Component с @ConditionalOnBean(StringRedisTemplate):
 * условие на сканируемом компоненте проверяется до авто-конфигурации Redis,
 * поэтому всегда побеждала заглушка, и Idempotency-Key на POST /orders ничего
 * не делал. Здесь выбор идёт после автоконфигурации Redis.
 */
// Boot 4 переименовал автоконфигурацию Redis; afterName с обоими именами — неизвестное игнорируется.
@AutoConfiguration(afterName = {
        "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"})
public class IdempotencyAutoConfiguration {

    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnMissingBean(IdempotencyService.class)
    IdempotencyService redisIdempotencyService(StringRedisTemplate redis) {
        return new RedisIdempotencyService(redis);
    }

    @Bean
    @ConditionalOnMissingBean(IdempotencyService.class)
    IdempotencyService noopIdempotencyService() {
        return new NoopIdempotencyService();
    }
}
