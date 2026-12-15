package kz.foodsave.shared.security.idempotency;


import java.time.Duration;
import java.util.Optional;

public class NoopIdempotencyService implements IdempotencyService {

    @Override
    public Optional<IdempotentResponse> findByKey(String key, String actorId, String endpoint) {
        return Optional.empty();
    }

    @Override
    public void save(String key, String actorId, String endpoint, String requestHash,
                     String responseBody, Duration ttl) {
    }
}
