package kz.foodsave.shared.security.idempotency;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IdempotencyAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IdempotencyAutoConfiguration.class));

    @Test
    void usesRedisWhenATemplateExists() {
        runner.withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(ctx -> assertThat(ctx).getBean(IdempotencyService.class).isInstanceOf(RedisIdempotencyService.class));
    }

    @Test
    void fallsBackToNoopWithoutRedis() {
        runner.run(ctx -> assertThat(ctx).getBean(IdempotencyService.class).isInstanceOf(NoopIdempotencyService.class));
    }
}
