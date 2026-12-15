package kz.foodsave.userservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.loyalty.LoyaltyServiceGrpc;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
public class MeGrpcClients {

    private final String partnerTarget;
    private final String loyaltyTarget;

    private ManagedChannel partnerChannel;
    private ManagedChannel loyaltyChannel;
    private PartnerServiceGrpc.PartnerServiceBlockingStub partnerStub;
    private LoyaltyServiceGrpc.LoyaltyServiceBlockingStub loyaltyStub;

    public MeGrpcClients(@Value("${foodsave.grpc.client.partner:localhost:9083}") String partnerTarget,
                         @Value("${foodsave.grpc.client.loyalty:localhost:9092}") String loyaltyTarget) {
        this.partnerTarget = partnerTarget;
        this.loyaltyTarget = loyaltyTarget;
    }

    @PostConstruct
    void init() {
        this.partnerChannel = ManagedChannelBuilder.forTarget(partnerTarget).usePlaintext().build();
        this.loyaltyChannel = ManagedChannelBuilder.forTarget(loyaltyTarget).usePlaintext().build();
        this.partnerStub = PartnerServiceGrpc.newBlockingStub(partnerChannel);
        this.loyaltyStub = LoyaltyServiceGrpc.newBlockingStub(loyaltyChannel);
    }

    public PartnerServiceGrpc.PartnerServiceBlockingStub partner() { return partnerStub; }
    public LoyaltyServiceGrpc.LoyaltyServiceBlockingStub loyalty() { return loyaltyStub; }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{partnerChannel, loyaltyChannel}) {
            if (ch != null) {
                try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
