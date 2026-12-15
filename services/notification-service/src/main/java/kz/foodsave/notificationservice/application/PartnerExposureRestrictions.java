package kz.foodsave.notificationservice.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.notificationservice.config.RabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.partner.PartnerExposureChangedEvent;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/** Blocks promotional sends for partners under the two-week critical SLA rule. */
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
        return Boolean.TRUE.equals(redis.hasKey("partner:exposure:restricted:" + partnerId));
    }

    @RabbitListener(queues = RabbitTopology.PARTNER_EXPOSURE_QUEUE)
    public void onPolicy(FoodSaveEvent<Object> envelope) {
        PartnerExposureChangedEvent event = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
        String key = "partner:exposure:restricted:" + UUID.fromString(event.partnerId());
        if (event.restrictExposure()) redis.opsForValue().set(key, "1", TTL);
        else redis.delete(key);
    }
}
