package kz.foodsave.analyticsservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.analyticsservice.application.AnalyticsService;
import kz.foodsave.analyticsservice.application.PartnerActivityScoreService;
import kz.foodsave.analyticsservice.domain.PartnerStats;
import kz.foodsave.analyticsservice.domain.PlatformStats;
import kz.foodsave.proto.analytics.AnalyticsServiceGrpc;
import kz.foodsave.proto.analytics.PartnerActivityRequest;
import kz.foodsave.proto.analytics.PartnerActivityResponse;
import kz.foodsave.proto.analytics.PartnerStatsRequest;
import kz.foodsave.proto.analytics.PartnerStatsResponse;
import kz.foodsave.proto.analytics.PlatformStatsRequest;
import kz.foodsave.proto.analytics.PlatformStatsResponse;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AnalyticsGrpcService extends AnalyticsServiceGrpc.AnalyticsServiceImplBase {

    private final AnalyticsService analytics;
    private final PartnerActivityScoreService activity;

    public AnalyticsGrpcService(AnalyticsService analytics, PartnerActivityScoreService activity) {
        this.analytics = analytics;
        this.activity = activity;
    }

    @Override
    public void getPartnerActivity(PartnerActivityRequest req, StreamObserver<PartnerActivityResponse> obs) {
        PartnerActivityScoreService.Score s = activity.forPartner(
                UUID.fromString(req.getPartnerId()), req.getDays() > 0 ? req.getDays() : 30);
        obs.onNext(PartnerActivityResponse.newBuilder()
                .setTier(s.tier().name())
                .setOrders(s.orders())
                .setPreviousOrders(s.previousOrders())
                .setGrowthPct(s.growthPct())
                .build());
        obs.onCompleted();
    }

    @Override
    public void getPartnerStats(PartnerStatsRequest req, StreamObserver<PartnerStatsResponse> obs) {
        PartnerStats s = analytics.partnerStats(UUID.fromString(req.getPartnerId()), req.getPeriod());
        obs.onNext(PartnerStatsResponse.newBuilder()
                .setTotalOrders(s.totalOrders())
                .setGmvCents(s.gmv().movePointRight(2).longValue())
                .setSavedFoodGrams(s.savedFoodGrams())
                .setAvgOrderValue(s.avgOrderValue().doubleValue())
                .build());
        obs.onCompleted();
    }

    @Override
    public void getPlatformStats(PlatformStatsRequest req, StreamObserver<PlatformStatsResponse> obs) {
        PlatformStats s = analytics.platformStats(req.getPeriod());
        obs.onNext(PlatformStatsResponse.newBuilder()
                .setDau(s.activeUsers())
                .setMau(s.activeUsers())
                .setGmvCents(s.gmv().movePointRight(2).longValue())
                .setActivePartners(s.activePartners())
                .setSavedFoodKg(s.savedFoodGrams() / 1000)
                .build());
        obs.onCompleted();
    }
}
