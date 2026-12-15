package kz.foodsave.orderservice.application;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

@Component
public class CodeValidationRateLimiter {

    private static final int MAX_FAILS = 5;
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private static final Duration BLOCK = Duration.ofMinutes(15);

    private final StringRedisTemplate redis;

    public CodeValidationRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public boolean isBlocked(UUID partnerId) {
        return Boolean.TRUE.equals(redis.hasKey(blockKey(partnerId)));
    }

    public void recordFail(UUID partnerId) {
        String key = failKey(partnerId);
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redis.expire(key, WINDOW);
        }
        if (count != null && count >= MAX_FAILS) {
            redis.opsForValue().set(blockKey(partnerId), "1", BLOCK);
            redis.delete(key);
        }
    }

    public void resetOnSuccess(UUID partnerId) {
        redis.delete(failKey(partnerId));
    }

    private static String failKey(UUID p)  { return "ordercode:fail:" + p; }
    private static String blockKey(UUID p) { return "ordercode:block:" + p; }
}
