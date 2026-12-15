package kz.foodsave.shared.security.idempotency;

import java.time.Duration;
import java.util.Optional;

/**
 * Replay-safe защита для критичных POST-эндпоинтов.
 *
 * <p>Использование (упрощённо):</p>
 * <pre>
 *   String key = req.getHeader("Idempotency-Key");
 *   var cached = idempotency.findByKey(key, actorId, "POST /orders");
 *   if (cached.isPresent()) return ResponseEntity.ok(cached.get().responseBody());
 *
 *   var resp = orderService.create(...);
 *   idempotency.save(key, actorId, "POST /orders", reqHash, resp);
 * </pre>
 *
 * Контракт:
 *  - key уникален в рамках (actorId, endpoint)
 *  - TTL по умолчанию 24 часа (см. реализацию)
 *  - requestHash защищает от reuse того же ключа с другим payload (=> 422)
 */
public interface IdempotencyService {

    Optional<IdempotentResponse> findByKey(String key, String actorId, String endpoint);

    void save(String key, String actorId, String endpoint, String requestHash,
              String responseBody, Duration ttl);

    /** Проверка консистентности requestHash при reuse ключа. */
    default boolean matches(IdempotentResponse cached, String currentRequestHash) {
        return cached != null && cached.requestHash().equals(currentRequestHash);
    }
}
