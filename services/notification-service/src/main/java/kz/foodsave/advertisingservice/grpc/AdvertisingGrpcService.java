package kz.foodsave.advertisingservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.advertisingservice.application.AdvertisingService;
import kz.foodsave.advertisingservice.domain.Campaign;
import kz.foodsave.proto.advertising.Ad;
import kz.foodsave.proto.advertising.AdsResponse;
import kz.foodsave.proto.advertising.AdvertisingServiceGrpc;
import kz.foodsave.proto.advertising.Banner;
import kz.foodsave.proto.advertising.BannersResponse;
import kz.foodsave.proto.advertising.GeoTargetRequest;
import kz.foodsave.proto.advertising.GetBannersRequest;
import kz.foodsave.proto.advertising.TrackImpressionRequest;
import kz.foodsave.proto.advertising.TrackResult;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AdvertisingGrpcService extends AdvertisingServiceGrpc.AdvertisingServiceImplBase {

    private final AdvertisingService ads;

    public AdvertisingGrpcService(AdvertisingService ads) {
        this.ads = ads;
    }

    @Override
    public void getActiveBanners(GetBannersRequest req, StreamObserver<BannersResponse> obs) {
        UUID userId = req.getUserId().isBlank() ? null : UUID.fromString(req.getUserId());
        UUID cityId = req.getCityId().isBlank() ? null : UUID.fromString(req.getCityId());
        BannersResponse.Builder b = BannersResponse.newBuilder();
        for (Campaign c : ads.activeBanners(req.getPlacement(), nullIfBlank(req.getLocale()), cityId, userId)) {
            b.addBanners(Banner.newBuilder()
                    .setId(c.getId().toString())
                    .setCampaignId(c.getId().toString())
                    .setImageUrl(c.getImageUrl() == null ? "" : c.getImageUrl())
                    .setDeepLink(c.getDeepLink() == null ? "" : c.getDeepLink())
                    .setWeight(c.getWeight())
                    .build());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void trackImpression(TrackImpressionRequest req, StreamObserver<TrackResult> obs) {
        UUID userId = req.getUserId().isBlank() ? null : UUID.fromString(req.getUserId());
        ads.trackImpression(UUID.fromString(req.getCampaignId()), userId, req.getPlacement());
        obs.onNext(TrackResult.newBuilder().setSuccess(true).build());
        obs.onCompleted();
    }

    @Override
    public void getGeoTargetedAds(GeoTargetRequest req, StreamObserver<AdsResponse> obs) {
        UUID userId = req.getUserId().isBlank() ? null : UUID.fromString(req.getUserId());
        UUID cityId = req.getCityId().isBlank() ? null : UUID.fromString(req.getCityId());
        AdsResponse.Builder b = AdsResponse.newBuilder();
        for (Campaign c : ads.activeGeoPushes(req.getLatitude(), req.getLongitude(), cityId, userId)) {
            b.addAds(Ad.newBuilder()
                    .setId(c.getId().toString())
                    .setCampaignId(c.getId().toString())
                    .setTitle(c.getTitle() == null ? "" : c.getTitle())
                    .setBody(c.getBody() == null ? "" : c.getBody())
                    .setDeepLink(c.getDeepLink() == null ? "" : c.getDeepLink())
                    .build());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    private static String nullIfBlank(String s) { return s == null || s.isBlank() ? null : s; }
}
