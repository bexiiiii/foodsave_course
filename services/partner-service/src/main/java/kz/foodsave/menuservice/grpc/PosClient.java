package kz.foodsave.menuservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.menuservice.api.dto.MenuDtos;
import kz.foodsave.proto.pos.PosIntegrationServiceGrpc;
import kz.foodsave.proto.pos.SyncMenuRequest;
import kz.foodsave.proto.pos.SyncResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class PosClient {

    private static final Logger log = LoggerFactory.getLogger(PosClient.class);

    private final String target;
    private ManagedChannel channel;
    private PosIntegrationServiceGrpc.PosIntegrationServiceBlockingStub stub;

    public PosClient(@Value("${foodsave.grpc.client.pos-integration:localhost:9085}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = PosIntegrationServiceGrpc.newBlockingStub(channel);
        log.info("PosClient configured for {}", target);
    }

    public MenuDtos.SyncResponse syncMenu(UUID partnerId) {
        try {
            SyncResult res = stub.withDeadlineAfter(60, TimeUnit.SECONDS)
                    .syncMenu(SyncMenuRequest.newBuilder().setPartnerId(partnerId.toString()).build());
            return new MenuDtos.SyncResponse(res.getItemsSynced(), res.getItemsFailed(), res.getErrorMessage());
        } catch (Exception e) {
            log.warn("POS sync failed for partner {}: {}", partnerId, e.getMessage());
            return new MenuDtos.SyncResponse(0, 0, e.getMessage());
        }
    }

    @PreDestroy
    void shutdown() {
        if (channel != null) {
            try {
                channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
