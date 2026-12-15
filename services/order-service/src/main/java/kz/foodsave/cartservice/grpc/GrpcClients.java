package kz.foodsave.cartservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.order.OrderServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Имя бина своё: в order-service есть свой GrpcClients. */
@Component("cartGrpcClients")
public class GrpcClients {

    private final String boxTarget;
    private final String orderTarget;

    private ManagedChannel boxChannel;
    private ManagedChannel orderChannel;
    private BoxServiceGrpc.BoxServiceBlockingStub boxStub;
    private OrderServiceGrpc.OrderServiceBlockingStub orderStub;

    public GrpcClients(@Value("${foodsave.grpc.client.box:localhost:9086}") String boxTarget,
                       @Value("${foodsave.grpc.client.order:localhost:9087}") String orderTarget) {
        this.boxTarget = boxTarget;
        this.orderTarget = orderTarget;
    }

    @PostConstruct
    void init() {
        this.boxChannel = ManagedChannelBuilder.forTarget(boxTarget).usePlaintext().build();
        this.orderChannel = ManagedChannelBuilder.forTarget(orderTarget).usePlaintext().build();
        this.boxStub = BoxServiceGrpc.newBlockingStub(boxChannel);
        this.orderStub = OrderServiceGrpc.newBlockingStub(orderChannel);
    }

    public BoxServiceGrpc.BoxServiceBlockingStub box() { return boxStub; }
    public OrderServiceGrpc.OrderServiceBlockingStub order() { return orderStub; }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{boxChannel, orderChannel}) {
            if (ch != null) {
                try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
