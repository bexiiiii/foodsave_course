package kz.foodsave.partnerservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.analytics.AnalyticsServiceGrpc;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.proto.review.ReviewServiceGrpc;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * gRPC клиенты для агрегации в /partners/me/dashboard.
 * Параллельные вызовы с timeout 200ms — см. PartnerDashboardService.
 */
@Component
public class DashboardGrpcClients {

    private final String orderTarget;
    private final String boxTarget;
    private final String reviewTarget;
    private final String userTarget;
    private final String analyticsTarget;

    private ManagedChannel orderChannel;
    private ManagedChannel boxChannel;
    private ManagedChannel reviewChannel;
    private ManagedChannel userChannel;
    private ManagedChannel analyticsChannel;

    private OrderServiceGrpc.OrderServiceBlockingStub orderStub;
    private BoxServiceGrpc.BoxServiceBlockingStub boxStub;
    private ReviewServiceGrpc.ReviewServiceBlockingStub reviewStub;
    private UserServiceGrpc.UserServiceBlockingStub userStub;
    private AnalyticsServiceGrpc.AnalyticsServiceBlockingStub analyticsStub;

    public DashboardGrpcClients(
            @Value("${foodsave.grpc.client.order:localhost:9087}") String orderTarget,
            @Value("${foodsave.grpc.client.box:localhost:9086}") String boxTarget,
            @Value("${foodsave.grpc.client.review:localhost:9083}") String reviewTarget,
            @Value("${foodsave.grpc.client.user:localhost:9082}") String userTarget,
            @Value("${foodsave.grpc.client.analytics:localhost:9093}") String analyticsTarget) {
        this.orderTarget = orderTarget;
        this.boxTarget = boxTarget;
        this.reviewTarget = reviewTarget;
        this.userTarget = userTarget;
        this.analyticsTarget = analyticsTarget;
    }

    @PostConstruct
    void init() {
        this.orderChannel = ManagedChannelBuilder.forTarget(orderTarget).usePlaintext().build();
        this.boxChannel = ManagedChannelBuilder.forTarget(boxTarget).usePlaintext().build();
        this.reviewChannel = ManagedChannelBuilder.forTarget(reviewTarget).usePlaintext().build();
        this.userChannel = ManagedChannelBuilder.forTarget(userTarget).usePlaintext().build();
        this.analyticsChannel = ManagedChannelBuilder.forTarget(analyticsTarget).usePlaintext().build();
        this.orderStub = OrderServiceGrpc.newBlockingStub(orderChannel);
        this.boxStub = BoxServiceGrpc.newBlockingStub(boxChannel);
        this.reviewStub = ReviewServiceGrpc.newBlockingStub(reviewChannel);
        this.userStub = UserServiceGrpc.newBlockingStub(userChannel);
        this.analyticsStub = AnalyticsServiceGrpc.newBlockingStub(analyticsChannel);
    }

    public OrderServiceGrpc.OrderServiceBlockingStub order() { return orderStub; }
    public BoxServiceGrpc.BoxServiceBlockingStub box() { return boxStub; }
    public ReviewServiceGrpc.ReviewServiceBlockingStub review() { return reviewStub; }
    public UserServiceGrpc.UserServiceBlockingStub user() { return userStub; }
    public AnalyticsServiceGrpc.AnalyticsServiceBlockingStub analytics() { return analyticsStub; }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{orderChannel, boxChannel, reviewChannel, userChannel, analyticsChannel}) {
            if (ch != null) {
                try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
