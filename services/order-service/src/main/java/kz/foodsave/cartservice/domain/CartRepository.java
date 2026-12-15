package kz.foodsave.cartservice.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import kz.foodsave.cartservice.config.CartJacksonConfig;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Repository
public class CartRepository {

    private static final Logger log = LoggerFactory.getLogger(CartRepository.class);
    private static final String KEY_PREFIX = "cart:";
    private static final String GUEST_KEY_PREFIX = "cart:guest:";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final Duration ttl;

    public CartRepository(StringRedisTemplate redis,
                          @Qualifier(CartJacksonConfig.NAME) ObjectMapper mapper,
                          @Value("${foodsave.cart.ttl-hours:24}") int ttlHours) {
        this.redis = redis;
        this.mapper = mapper;
        this.ttl = Duration.ofHours(Math.max(1, ttlHours));
    }

    public Optional<Cart> findByUserId(UUID userId) {
        String raw = redis.opsForValue().get(key(userId));
        if (raw == null) return Optional.empty();
        try {
            return Optional.of(mapper.readValue(raw, Cart.class));
        } catch (Exception e) {
            log.warn("Failed to deserialize cart for user {}: {}", userId, e.getMessage());
            redis.delete(key(userId));
            return Optional.empty();
        }
    }

    /** Sliding TTL — каждый write обновляет expire. */
    public Cart save(Cart cart) {
        try {
            String json = mapper.writeValueAsString(cart);
            redis.opsForValue().set(key(cart.userId()), json, ttl);
            return cart;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist cart: " + e.getMessage(), e);
        }
    }

    public void delete(UUID userId) {
        redis.delete(key(userId));
    }

    /** TTL в секундах (для CartResponse). -1 — нет TTL, -2 — ключа нет. */
    public long ttlSeconds(UUID userId) {
        Long t = redis.getExpire(key(userId), TimeUnit.SECONDS);
        return t == null ? -2L : t;
    }

    private static String key(UUID userId) { return KEY_PREFIX + userId; }

    // ── guest cart (15.8.2) ────────────────────────────────────────────
    private static String guestKey(UUID guestCartId) { return GUEST_KEY_PREFIX + guestCartId; }

    public Optional<Cart> findGuest(UUID guestCartId) {
        String raw = redis.opsForValue().get(guestKey(guestCartId));
        if (raw == null) return Optional.empty();
        try { return Optional.of(mapper.readValue(raw, Cart.class)); }
        catch (Exception e) {
            log.warn("guest cart deserialize fail {}: {}", guestCartId, e.getMessage());
            redis.delete(guestKey(guestCartId));
            return Optional.empty();
        }
    }

    public Cart saveGuest(UUID guestCartId, Cart cart) {
        try {
            redis.opsForValue().set(guestKey(guestCartId), mapper.writeValueAsString(cart), ttl);
            return cart;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist guest cart: " + e.getMessage(), e);
        }
    }

    public void deleteGuest(UUID guestCartId) { redis.delete(guestKey(guestCartId)); }

    public long ttlSecondsGuest(UUID guestCartId) {
        Long t = redis.getExpire(guestKey(guestCartId), TimeUnit.SECONDS);
        return t == null ? -2L : t;
    }
}
