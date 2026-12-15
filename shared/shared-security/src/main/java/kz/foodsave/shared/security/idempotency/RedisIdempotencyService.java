package kz.foodsave.shared.security.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class RedisIdempotencyService implements IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyService.class);
    private static final Duration DEFAULT_TTL = Duration.ofHours(24);
    private static final String PREFIX = "idem:";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper = new ObjectMapper();

    public RedisIdempotencyService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<IdempotentResponse> findByKey(String key, String actorId, String endpoint) {
        String raw = redis.opsForValue().get(redisKey(key, actorId, endpoint));
        if (raw == null) return Optional.empty();
        try {
            Map<String, String> m = mapper.readValue(raw, Map.class);
            return Optional.of(new IdempotentResponse(
                    m.getOrDefault("requestHash", ""),
                    m.getOrDefault("responseBody", "")));
        } catch (Exception e) {
            log.warn("idempotency cache parse failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void save(String key, String actorId, String endpoint, String requestHash,
                     String responseBody, Duration ttl) {
        Map<String, String> m = new HashMap<>();
        m.put("requestHash", requestHash == null ? "" : requestHash);
        m.put("responseBody", responseBody == null ? "" : responseBody);
        try {
            redis.opsForValue().set(redisKey(key, actorId, endpoint),
                    mapper.writeValueAsString(m),
                    ttl == null ? DEFAULT_TTL : ttl);
        } catch (Exception e) {
            log.warn("idempotency cache write failed: {}", e.getMessage());
        }
    }

    private static String redisKey(String key, String actorId, String endpoint) {
        return PREFIX + endpoint + ":" + actorId + ":" + key;
    }
}
