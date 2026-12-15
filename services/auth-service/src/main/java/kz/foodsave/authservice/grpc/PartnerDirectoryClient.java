package kz.foodsave.authservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Владелец заведения по данным partner-service: {@code partners.keycloak_user_id}.
 * Нужен режиму «Войти как партнёр» — аккаунт владельца берём только отсюда,
 * а не из запроса админки.
 */
@Component
public class PartnerDirectoryClient {

    private static final Logger log = LoggerFactory.getLogger(PartnerDirectoryClient.class);
    private static final int DEADLINE_SECONDS = 5;

    private final String target;
    private ManagedChannel channel;
    private PartnerServiceGrpc.PartnerServiceBlockingStub stub;

    public PartnerDirectoryClient(@Value("${foodsave.grpc.client.partner:localhost:9083}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = PartnerServiceGrpc.newBlockingStub(channel);
    }

    public record PartnerOwner(UUID partnerId, String partnerName, String ownerKeycloakUserId) {}

    /** Пусто — заведения нет. Недоступность partner-service — ошибка, а не «нет заведения». */
    public Optional<PartnerOwner> find(UUID partnerId) {
        try {
            PartnerResponse p = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .getPartner(GetPartnerRequest.newBuilder().setId(partnerId.toString()).build());
            return Optional.of(new PartnerOwner(partnerId, p.getName(), p.getKeycloakUserId()));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) return Optional.empty();
            log.warn("partner-service GetPartner({}) at {} failed: {}", partnerId, target, e.getStatus());
            throw new FoodSaveException("PARTNER_SERVICE_UNAVAILABLE", "Не удалось получить данные заведения");
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        if (channel != null) channel.shutdown().awaitTermination(3, TimeUnit.SECONDS);
    }
}
