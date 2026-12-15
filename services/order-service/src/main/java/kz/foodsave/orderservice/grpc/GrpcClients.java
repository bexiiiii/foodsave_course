package kz.foodsave.orderservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.commission.CommissionServiceGrpc;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import kz.foodsave.proto.payment.PaymentServiceGrpc;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
public class GrpcClients {

    private final String boxTarget;
    private final String partnerTarget;
    private final String commissionTarget;
    private final String paymentTarget;
    private final String userTarget;

    private ManagedChannel boxChannel;
    private ManagedChannel partnerChannel;
    private ManagedChannel commissionChannel;
    private ManagedChannel paymentChannel;
    private ManagedChannel userChannel;

    private BoxServiceGrpc.BoxServiceBlockingStub boxStub;
    private PartnerServiceGrpc.PartnerServiceBlockingStub partnerStub;
    private CommissionServiceGrpc.CommissionServiceBlockingStub commissionStub;
    private PaymentServiceGrpc.PaymentServiceBlockingStub paymentStub;
    private UserServiceGrpc.UserServiceBlockingStub userStub;

    public GrpcClients(@Value("${foodsave.grpc.client.box:localhost:9086}") String boxTarget,
                       @Value("${foodsave.grpc.client.partner:localhost:9083}") String partnerTarget,
                       @Value("${foodsave.grpc.client.commission:localhost:9088}") String commissionTarget,
                       @Value("${foodsave.grpc.client.payment:localhost:9088}") String paymentTarget,
                       @Value("${foodsave.grpc.client.user:localhost:9082}") String userTarget) {
        this.boxTarget = boxTarget;
        this.partnerTarget = partnerTarget;
        this.commissionTarget = commissionTarget;
        this.paymentTarget = paymentTarget;
        this.userTarget = userTarget;
    }

    @PostConstruct
    void init() {
        this.boxChannel = ManagedChannelBuilder.forTarget(boxTarget).usePlaintext().build();
        this.partnerChannel = ManagedChannelBuilder.forTarget(partnerTarget).usePlaintext().build();
        this.commissionChannel = ManagedChannelBuilder.forTarget(commissionTarget).usePlaintext().build();
        this.paymentChannel = ManagedChannelBuilder.forTarget(paymentTarget).usePlaintext().build();
        this.userChannel = ManagedChannelBuilder.forTarget(userTarget).usePlaintext().build();
        this.boxStub = BoxServiceGrpc.newBlockingStub(boxChannel);
        this.partnerStub = PartnerServiceGrpc.newBlockingStub(partnerChannel);
        this.commissionStub = CommissionServiceGrpc.newBlockingStub(commissionChannel);
        this.paymentStub = PaymentServiceGrpc.newBlockingStub(paymentChannel);
        this.userStub = UserServiceGrpc.newBlockingStub(userChannel);
    }

    public BoxServiceGrpc.BoxServiceBlockingStub box() { return boxStub; }
    public PartnerServiceGrpc.PartnerServiceBlockingStub partner() { return partnerStub; }
    public CommissionServiceGrpc.CommissionServiceBlockingStub commission() { return commissionStub; }
    public PaymentServiceGrpc.PaymentServiceBlockingStub payment() { return paymentStub; }
    public UserServiceGrpc.UserServiceBlockingStub user() { return userStub; }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{boxChannel, partnerChannel, commissionChannel, paymentChannel, userChannel}) {
            if (ch != null) {
                try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
