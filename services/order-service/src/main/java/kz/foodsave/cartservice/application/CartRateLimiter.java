package kz.foodsave.cartservice.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

@Component
public class CartRateLimiter {

    private static final String ADD_PREFIX = "cart:rl:add:";
    private static final String CHECKOUT_PREFIX = "cart:rl:checkout:";
    private static final String READ_PREFIX = "cart:rl:read:";

    private final StringRedisTemplate redis;
    private final int addLimit;
    private final int checkoutLimit;
    private final int readLimit;

    public CartRateLimiter(StringRedisTemplate redis,
                           @Value("${foodsave.cart.rate-limit.add-per-5min:60}") int addLimit,
                           @Value("${foodsave.cart.rate-limit.checkout-per-min:3}") int checkoutLimit,
                           @Value("${foodsave.cart.rate-limit.read-per-min:60}") int readLimit) {
        this.redis = redis;
        this.addLimit = addLimit;
        this.checkoutLimit = checkoutLimit;
        this.readLimit = readLimit;
    }

    public void checkAdd(UUID userId) {
        consume(ADD_PREFIX + userId, addLimit, Duration.ofMinutes(5));
    }

    public void checkCheckout(UUID userId) {
        consume(CHECKOUT_PREFIX + userId, checkoutLimit, Duration.ofMinutes(1));
    }

    public void checkRead(UUID userId) {
        consume(READ_PREFIX + userId, readLimit, Duration.ofMinutes(1));
    }

    private void consume(String key, int limit, Duration window) {
        Long n = redis.opsForValue().increment(key);
        if (n != null && n == 1L) redis.expire(key, window);
        if (n != null && n > limit) {
            throw new RateLimitExceededException(
                    "Rate limit exceeded: " + key.substring(0, key.lastIndexOf(':')) + " " + n + "/" + limit);
        }
    }

    public static class RateLimitExceededException extends RuntimeException {
        public RateLimitExceededException(String m) { super(m); }
    }
}
