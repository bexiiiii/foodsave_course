package kz.foodsave.paymentservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.commission.CommissionServiceGrpc;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
public class PaymentGrpcClients {

    private final String commissionTarget;
    private final String partnerTarget;
    private final String orderTarget;

    private ManagedChannel commissionChannel;
    private ManagedChannel partnerChannel;
    private ManagedChannel orderChannel;
    private CommissionServiceGrpc.CommissionServiceBlockingStub commissionStub;
    private PartnerServiceGrpc.PartnerServiceBlockingStub partnerStub;
    private OrderServiceGrpc.OrderServiceBlockingStub orderStub;

    public PaymentGrpcClients(@Value("${foodsave.grpc.client.commission:localhost:9088}") String commissionTarget,
                              @Value("${foodsave.grpc.client.partner:localhost:9083}") String partnerTarget,
                              @Value("${foodsave.grpc.client.order:localhost:9087}") String orderTarget) {
        this.commissionTarget = commissionTarget;
        this.partnerTarget = partnerTarget;
        this.orderTarget = orderTarget;
    }

    @PostConstruct
    void init() {
        this.commissionChannel = ManagedChannelBuilder.forTarget(commissionTarget).usePlaintext().build();
        this.partnerChannel = ManagedChannelBuilder.forTarget(partnerTarget).usePlaintext().build();
        this.commissionStub = CommissionServiceGrpc.newBlockingStub(commissionChannel);
        this.partnerStub = PartnerServiceGrpc.newBlockingStub(partnerChannel);
        this.orderChannel = ManagedChannelBuilder.forTarget(orderTarget).usePlaintext().build();
        this.orderStub = OrderServiceGrpc.newBlockingStub(orderChannel);
    }

    public CommissionServiceGrpc.CommissionServiceBlockingStub commission() { return commissionStub; }
    public PartnerServiceGrpc.PartnerServiceBlockingStub partner() { return partnerStub; }
    public OrderServiceGrpc.OrderServiceBlockingStub order() { return orderStub; }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{commissionChannel, partnerChannel, orderChannel}) {
            if (ch != null) {
                try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
