package kz.foodsave.analyticsservice.application;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Названия заведений для ежедневного отчёта: в order_facts есть только partner_id,
 * а «3f2b6c1e» в Telegram команде ничего не говорит. partner-service недоступен —
 * отчёт всё равно уходит, вместо названия короткий id.
 */
@Component
public class PartnerNames {

    private static final Logger log = LoggerFactory.getLogger(PartnerNames.class);

    private final ManagedChannel channel;
    private final PartnerServiceGrpc.PartnerServiceBlockingStub partners;

    public PartnerNames(@Value("${foodsave.grpc.client.partner:localhost:9083}") String target) {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.partners = PartnerServiceGrpc.newBlockingStub(channel);
    }

    /** Название по id; не нашли — первые 8 символов id. Порядок ключей — порядок входа. */
    public Map<UUID, String> resolve(Collection<UUID> ids) {
        Map<UUID, String> out = new LinkedHashMap<>();
        for (UUID id : ids) {
            if (id == null || out.containsKey(id)) continue;
            out.put(id, lookup(id));
        }
        return out;
    }

    private String lookup(UUID id) {
        try {
            String name = partners.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPartner(GetPartnerRequest.newBuilder().setId(id.toString()).build())
                    .getName();
            if (name != null && !name.isBlank()) return name;
        } catch (Exception e) {
            log.warn("partner name for {} unavailable: {}", id, e.getMessage());
        }
        return shortId(id);
    }

    static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    @PreDestroy
    void close() {
        channel.shutdownNow();
    }
}
