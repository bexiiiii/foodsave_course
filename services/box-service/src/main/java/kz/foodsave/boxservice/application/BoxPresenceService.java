package kz.foodsave.boxservice.application;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Live viewers are ephemeral Redis sessions, not an approximation based on
 * lifetime views. One authenticated person is counted once per box and their
 * heartbeat expires after 90 seconds.
 */
@Service
public class BoxPresenceService {

    private static final Duration TTL = Duration.ofSeconds(90);
    private final StringRedisTemplate redis;

    public BoxPresenceService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public long heartbeat(UUID boxId, String viewerId) {
        long now = System.currentTimeMillis();
        String key = key(boxId);
        redis.opsForZSet().add(key, viewerId, now + TTL.toMillis());
        redis.opsForZSet().removeRangeByScore(key, Double.NEGATIVE_INFINITY, now);
        redis.expire(key, TTL.plusSeconds(15));
        Long count = redis.opsForZSet().zCard(key);
        return count == null ? 0 : count;
    }

    /** Счётчики для страницы ленты — одним pipeline, а не двумя командами Redis на бокс. */
    public Map<UUID, Long> counts(Collection<UUID> boxIds) {
        Map<UUID, Long> result = new HashMap<>();
        if (boxIds.isEmpty()) return result;
        long now = System.currentTimeMillis();
        java.util.List<UUID> ids = java.util.List.copyOf(boxIds);
        java.util.List<Object> replies = redis.executePipelined(
                (org.springframework.data.redis.core.RedisCallback<Object>) conn -> {
                    for (UUID boxId : ids) {
                        byte[] key = key(boxId).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        conn.zSetCommands().zRemRangeByScore(key, Double.NEGATIVE_INFINITY, now);
                        conn.zSetCommands().zCard(key);
                    }
                    return null;
                });
        for (int i = 0; i < ids.size(); i++) {
            Object card = replies.get(i * 2 + 1);
            result.put(ids.get(i), card instanceof Number n ? n.longValue() : 0L);
        }
        return result;
    }

    private static String key(UUID boxId) {
        return "box:presence:" + boxId;
    }
}
