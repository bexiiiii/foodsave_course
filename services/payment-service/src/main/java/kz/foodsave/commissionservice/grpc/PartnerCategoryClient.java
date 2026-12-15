package kz.foodsave.commissionservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Категория заведения для расчёта комиссии.
 *
 * <p>В запросе на расчёт (CalculateRequest) есть только partner_id, поэтому
 * категорию спрашиваем у partner-service (GetPartner → category_id) и держим
 * в Redis несколько минут: расчёт идёт на каждый заказ и платёж.</p>
 *
 * <p>Если partner-service недоступен, категория считается неизвестной и
 * расчёт идёт по глобальной ставке — заказ из-за справочника не падает.</p>
 */
@Component
public class PartnerCategoryClient {

    private static final Logger log = LoggerFactory.getLogger(PartnerCategoryClient.class);
    private static final String KEY_PREFIX = "commission:partner-category:";
    private static final String NONE = "-";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final String target;
    private final StringRedisTemplate redis;
    private ManagedChannel channel;
    private PartnerServiceGrpc.PartnerServiceBlockingStub stub;

    public PartnerCategoryClient(@Value("${foodsave.grpc.client.partner:localhost:9083}") String target,
                                 StringRedisTemplate redis) {
        this.target = target;
        this.redis = redis;
    }

    @PostConstruct
    void init() {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = PartnerServiceGrpc.newBlockingStub(channel);
    }

    @PreDestroy
    void shutdown() {
        if (channel == null) return;
        try {
            channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Основная категория заведения (partners.category_id) или пусто. */
    public Optional<UUID> categoryOf(UUID partnerId) {
        String key = KEY_PREFIX + partnerId;
        String cached = null;
        try {
            cached = redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            log.debug("Redis unavailable for partner category cache: {}", e.getMessage());
        }
        if (cached != null) {
            return NONE.equals(cached) ? Optional.empty() : parse(cached);
        }
        String raw;
        try {
            raw = stub.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPartner(GetPartnerRequest.newBuilder().setId(partnerId.toString()).build())
                    .getCategoryId();
        } catch (StatusRuntimeException e) {
            log.warn("Partner {} category lookup failed ({}), falling back to global rate",
                    partnerId, e.getStatus().getCode());
            return Optional.empty();
        }
        Optional<UUID> category = raw == null || raw.isBlank() ? Optional.empty() : parse(raw);
        try {
            redis.opsForValue().set(key, category.map(UUID::toString).orElse(NONE), CACHE_TTL);
        } catch (RuntimeException e) {
            log.debug("Redis unavailable for partner category cache: {}", e.getMessage());
        }
        return category;
    }

    private static Optional<UUID> parse(String s) {
        try {
            return Optional.of(UUID.fromString(s));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
