package kz.foodsave.analyticsservice.application;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Город, координаты и название заведения для гео-аналитики: в order_facts есть только
 * partner_id. Ответы partner-service кэшируются на 15 минут — заведения переезжают редко,
 * а экран гео-аналитики открывают часто. partner-service недоступен — заведение уходит
 * в отчёт без города (cityId = null), отчёт всё равно строится.
 */
@Component
public class PartnerDirectory {

    private static final Logger log = LoggerFactory.getLogger(PartnerDirectory.class);
    private static final Duration TTL = Duration.ofMinutes(15);

    /** cityId / координаты пустые, если partner-service не ответил или заведения нет. */
    public record Entry(String name, String cityId, Double latitude, Double longitude, Instant at) {}

    private final ManagedChannel channel;
    private final PartnerServiceGrpc.PartnerServiceBlockingStub partners;
    private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();

    public PartnerDirectory(@Value("${foodsave.grpc.client.partner:localhost:9083}") String target) {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.partners = PartnerServiceGrpc.newBlockingStub(channel);
    }

    /** Карточки по id; сервис лёг — остальные id в этом вызове не спрашиваем, а ставим заглушку. */
    public Map<UUID, Entry> resolve(Collection<UUID> ids) {
        Map<UUID, Entry> out = new HashMap<>();
        Instant now = Instant.now();
        boolean down = false;
        for (UUID id : ids) {
            if (id == null || out.containsKey(id)) continue;
            Entry hit = cache.get(id);
            if (hit != null && hit.at().plus(TTL).isAfter(now)) {
                out.put(id, hit);
                continue;
            }
            Entry e = down ? null : lookup(id, now);
            if (e == null) {
                down = true;
                out.put(id, hit != null ? hit : new Entry(PartnerNames.shortId(id), null, null, null, now));
                continue;
            }
            cache.put(id, e);
            out.put(id, e);
        }
        return out;
    }

    /** null — сервис недоступен (кэшировать нельзя); NOT_FOUND — заведения нет, кэшируем пустую карточку. */
    private Entry lookup(UUID id, Instant now) {
        try {
            PartnerResponse p = partners.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPartner(GetPartnerRequest.newBuilder().setId(id.toString()).build());
            String name = p.getName() == null || p.getName().isBlank() ? PartnerNames.shortId(id) : p.getName();
            String city = p.getCityId() == null || p.getCityId().isBlank() ? null : p.getCityId();
            boolean located = p.getLatitude() != 0 || p.getLongitude() != 0;
            return new Entry(name, city, located ? p.getLatitude() : null, located ? p.getLongitude() : null, now);
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return new Entry(PartnerNames.shortId(id), null, null, null, now);
            }
            log.warn("partner {} unavailable for geo analytics: {}", id, e.getStatus());
            return null;
        } catch (Exception e) {
            log.warn("partner {} unavailable for geo analytics: {}", id, e.getMessage());
            return null;
        }
    }

    @PreDestroy
    void shutdown() {
        channel.shutdown();
        try {
            if (!channel.awaitTermination(2, TimeUnit.SECONDS)) channel.shutdownNow();
        } catch (InterruptedException e) {
            channel.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
