package kz.foodsave.boxservice.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.boxservice.config.BoxRabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.partner.PartnerExposureChangedEvent;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/** Redis projection of the analytics policy, deliberately scoped to promotion. */
@Component
public class PartnerExposureRestrictions {
    private static final Duration TTL = Duration.ofHours(8);
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public PartnerExposureRestrictions(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    public boolean isRestricted(UUID partnerId) {
        return Boolean.TRUE.equals(redis.hasKey(key(partnerId)));
    }

    /** Те из заведений, кому ограничен показ, — одним MGET на страницу ленты. */
    public java.util.Set<UUID> restrictedAmong(java.util.Collection<UUID> partnerIds) {
        java.util.List<UUID> ids = java.util.List.copyOf(new java.util.LinkedHashSet<>(partnerIds));
        if (ids.isEmpty()) return java.util.Set.of();
        java.util.List<String> values = redis.opsForValue().multiGet(ids.stream().map(PartnerExposureRestrictions::key).toList());
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (int i = 0; values != null && i < ids.size(); i++) if (values.get(i) != null) out.add(ids.get(i));
        return out;
    }

    @RabbitListener(queues = BoxRabbitTopology.Q_PARTNER_EXPOSURE)
    public void onPolicy(FoodSaveEvent<Object> envelope) {
        PartnerExposureChangedEvent event = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
        UUID partnerId = UUID.fromString(event.partnerId());
        if (event.restrictExposure()) redis.opsForValue().set(key(partnerId), "1", TTL);
        else redis.delete(key(partnerId));
    }

    private static String key(UUID partnerId) { return "partner:exposure:restricted:" + partnerId; }
}
